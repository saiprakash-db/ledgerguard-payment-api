package com.ledgerguard.service;

import com.ledgerguard.config.RequestCorrelation;
import com.ledgerguard.dto.CreateTransferRequest;
import com.ledgerguard.dto.TransferResponse;
import com.ledgerguard.entity.AuditEventType;
import com.ledgerguard.entity.AuditReason;
import com.ledgerguard.entity.TransferIdempotencyRecord;
import com.ledgerguard.exception.AccountNotFoundException;
import com.ledgerguard.exception.IdempotencyConflictException;
import com.ledgerguard.exception.InvalidIdempotencyKeyException;
import com.ledgerguard.exception.InvalidTransferException;
import com.ledgerguard.exception.TransferConflictException;
import com.ledgerguard.repository.TransferIdempotencyRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.validation.annotation.Validated;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

@Service
@Validated
public class IdempotentTransferService {

    public static final String HEADER_NAME = "Idempotency-Key";
    public static final String KEY_PATTERN = "[A-Za-z0-9._-]{1,64}";

    private static final Pattern KEY_FORMAT = Pattern.compile(KEY_PATTERN);
    private static final String KEY_CONSTRAINT = "uk_transfer_idempotency_key";

    private final TransferIdempotencyRepository records;
    private final TransferService transfers;
    private final AuditService audit;
    private final TransactionTemplate readTransaction;
    private final TransactionTemplate writeTransaction;

    public IdempotentTransferService(TransferIdempotencyRepository records, TransferService transfers, AuditService audit,
                                     PlatformTransactionManager transactionManager) {
        this.records = records;
        this.transfers = transfers;
        this.audit = audit;
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readTransaction.setReadOnly(true);
        this.writeTransaction = new TransactionTemplate(transactionManager);
        this.writeTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Result execute(String key, @Valid @NotNull CreateTransferRequest request) {
        if (key == null || !KEY_FORMAT.matcher(key).matches()) {
            throw new InvalidIdempotencyKeyException();
        }

        byte[] encodedKey = key.getBytes(StandardCharsets.US_ASCII);
        String fingerprint = TransferRequestFingerprint.of(request);
        String correlationId = RequestCorrelation.currentOrCreate();
        Optional<StoredResult> existing = readResult(encodedKey);
        if (existing.isPresent()) {
            return replay(existing.get(), fingerprint, request, correlationId);
        }

        AtomicInteger completion = new AtomicInteger(TransactionSynchronization.STATUS_UNKNOWN);
        try {
            writeTransaction.executeWithoutResult(status -> {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        completion.set(status);
                    }
                });
                // Flush the claim before obtaining account locks. Only one writer can own this key.
                TransferIdempotencyRecord claim =
                        records.saveAndFlush(new TransferIdempotencyRecord(encodedKey, fingerprint));
                TransferResponse payment = transfers.transfer(request, correlationId);
                claim.complete(payment.reference(), (short) HttpStatus.CREATED.value());
            });
        } catch (RuntimeException failure) {
            // The losing transaction has rolled back before this catch runs.
            boolean rolledBack = completion.get() == TransactionSynchronization.STATUS_ROLLED_BACK;
            if (rolledBack && failure instanceof DataIntegrityViolationException integrity && violatesKeyConstraint(integrity)) {
                return replay(requireStoredResult(encodedKey), fingerprint, request, correlationId);
            }
            auditFailure(request, correlationId, failure, rolledBack);
            throw failure;
        }

        return requireStoredResult(encodedKey).result();
    }

    private StoredResult requireStoredResult(byte[] key) {
        return readResult(key)
                .orElseThrow(() -> new IllegalStateException("Committed transfer response was unavailable."));
    }

    private Optional<StoredResult> readResult(byte[] key) {
        return readTransaction.execute(status -> records.findByIdempotencyKey(key).map(record -> {
            TransferResponse payment = transfers.get(UUID.fromString(record.getTransferReference()));
            return new StoredResult(record.getRequestFingerprint(), new Result(record.getResponseStatus(), payment));
        }));
    }

    private Result replay(StoredResult stored, String fingerprint, CreateTransferRequest request, String correlationId) {
        String reference = stored.result().response().reference();
        if (!stored.fingerprint().equals(fingerprint)) {
            audit.recordAttempt(AuditEventType.IDEMPOTENCY_CONFLICT, request, correlationId,
                    reference, AuditReason.KEY_PAYLOAD_MISMATCH);
            throw new IdempotencyConflictException();
        }
        audit.recordAttempt(AuditEventType.IDEMPOTENCY_REPLAYED, request, correlationId, reference, null);
        return stored.result();
    }

    private void auditFailure(CreateTransferRequest request, String correlationId, RuntimeException failure, boolean rolledBack) {
        if (!rolledBack) {
            audit.recordAttempt(AuditEventType.TRANSFER_OUTCOME_UNKNOWN, request, correlationId,
                    null, AuditReason.TRANSACTION_OUTCOME_UNKNOWN);
            return;
        }
        AuditReason rejection = switch (failure) {
            case AccountNotFoundException ignored -> AuditReason.ACCOUNT_NOT_FOUND;
            case InvalidTransferException invalid -> invalid.getReason();
            case TransferConflictException conflict -> conflict.getReason();
            default -> null;
        };
        if (rejection != null) {
            audit.recordAttempt(AuditEventType.TRANSFER_REJECTED, request, correlationId, null, rejection);
            return;
        }
        AuditReason reason = failure instanceof ConcurrencyFailureException
                ? AuditReason.DATABASE_CONTENTION : AuditReason.TRANSACTION_FAILED;
        audit.recordAttempt(AuditEventType.TRANSFER_ROLLED_BACK, request, correlationId, null, reason);
    }

    private boolean violatesKeyConstraint(DataIntegrityViolationException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                String name = violation.getConstraintName();
                return name != null && name.toLowerCase(Locale.ROOT).contains(KEY_CONSTRAINT);
            }
        }
        return false;
    }

    public record Result(int status, TransferResponse response) {
    }

    private record StoredResult(String fingerprint, Result result) {
    }
}
