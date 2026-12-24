package com.ledgerguard.service;

import com.ledgerguard.config.RequestCorrelation;
import com.ledgerguard.dto.AuditEventPage;
import com.ledgerguard.dto.AuditEventResponse;
import com.ledgerguard.dto.CreateTransferRequest;
import com.ledgerguard.entity.Account;
import com.ledgerguard.entity.AuditEvent;
import com.ledgerguard.entity.AuditEventType;
import com.ledgerguard.entity.AuditReason;
import com.ledgerguard.repository.AuditEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

@Service
public class AuditService {

    private static final Logger LOG = LoggerFactory.getLogger(AuditService.class);

    private final AuditEventRepository events;
    private final TransactionTemplate independentWrite;

    public AuditService(AuditEventRepository events, PlatformTransactionManager transactionManager) {
        this.events = events;
        this.independentWrite = new TransactionTemplate(transactionManager);
        this.independentWrite.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void accountCreated(Account account) {
        events.save(new AuditEvent(AuditEventType.ACCOUNT_CREATED, RequestCorrelation.currentOrCreate(),
                null, account.getId(), null, null, account.getBalance(), account.getCurrency(), null));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void transferRequested(CreateTransferRequest request, String correlationId, String reference) {
        appendTransfer(AuditEventType.TRANSFER_REQUESTED, request, correlationId, reference, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void transferCompleted(CreateTransferRequest request, String correlationId, String reference) {
        appendTransfer(AuditEventType.TRANSFER_COMPLETED, request, correlationId, reference, null);
    }

    public void recordAttempt(AuditEventType terminalEvent, CreateTransferRequest request, String correlationId,
                              String reference, AuditReason reason) {
        try {
            independentWrite.executeWithoutResult(status -> {
                appendTransfer(AuditEventType.TRANSFER_REQUESTED, request, correlationId, reference, null);
                appendTransfer(terminalEvent, request, correlationId, reference, reason);
            });
        } catch (RuntimeException failure) {
            LOG.atWarn()
                    .addKeyValue("audit_event_type", terminalEvent.name())
                    .addKeyValue("audit_correlation_id", correlationId)
                    .addKeyValue("failure_type", failure.getClass().getSimpleName())
                    .log("Could not persist independent audit attempt");
        }
    }

    @Transactional(readOnly = true)
    public AuditEventPage list(UUID reference, int page, int size) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id"));
        Page<AuditEvent> results = reference == null
                ? events.findAll(pageable)
                : events.findByTransferReference(reference.toString(), pageable);
        return new AuditEventPage(results.map(this::toResponse).getContent(), results.getNumber(),
                results.getSize(), results.getTotalElements(), results.getTotalPages());
    }

    private void appendTransfer(AuditEventType type, CreateTransferRequest request, String correlationId,
                                String reference, AuditReason reason) {
        events.save(new AuditEvent(type, correlationId, reference, null,
                request.senderAccountId(), request.receiverAccountId(), request.amount(), request.currency(), reason));
    }

    private AuditEventResponse toResponse(AuditEvent event) {
        return new AuditEventResponse(event.getId(), event.getEventType(), event.getOccurredAt(),
                event.getCorrelationId(), event.getTransferReference(), event.getAccountId(),
                event.getSenderAccountId(), event.getReceiverAccountId(), event.getAmount(), event.getCurrency(),
                event.getOutcome(), event.getReasonCode());
    }
}
