package com.ledgerguard.service;

import com.ledgerguard.dto.CreateTransferRequest;
import com.ledgerguard.dto.TransferResponse;
import com.ledgerguard.entity.Account;
import com.ledgerguard.entity.AuditReason;
import com.ledgerguard.entity.PaymentTransaction;
import com.ledgerguard.exception.AccountNotFoundException;
import com.ledgerguard.exception.InvalidTransferException;
import com.ledgerguard.exception.TransferConflictException;
import com.ledgerguard.exception.TransferNotFoundException;
import com.ledgerguard.repository.AccountRepository;
import com.ledgerguard.repository.PaymentTransactionRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

@Service
@Validated
@Transactional(readOnly = true)
public class TransferService {

    private static final BigDecimal MAX_BALANCE = new BigDecimal("99999999999999999.99");

    private final AccountRepository accounts;
    private final PaymentTransactionRepository payments;
    private final AuditService audit;

    public TransferService(AccountRepository accounts, PaymentTransactionRepository payments, AuditService audit) {
        this.accounts = accounts;
        this.payments = payments;
        this.audit = audit;
    }

    @Transactional
    public TransferResponse transfer(@NotNull @Valid CreateTransferRequest request, String correlationId) {
        long senderId = request.senderAccountId();
        long receiverId = request.receiverAccountId();
        if (senderId == receiverId) {
            throw new InvalidTransferException(AuditReason.SAME_ACCOUNT, "Sender and receiver must be different accounts.");
        }

        // Always take locks in ascending ID order, regardless of transfer direction.
        Account first = lockAccount(Math.min(senderId, receiverId));
        Account second = lockAccount(Math.max(senderId, receiverId));
        Account sender = first.getId() == senderId ? first : second;
        Account receiver = first.getId() == receiverId ? first : second;

        validateCurrency(request.currency(), sender, receiver);
        BigDecimal amount = request.amount().setScale(2, RoundingMode.UNNECESSARY);
        if (sender.getBalance().compareTo(amount) < 0) {
            throw new TransferConflictException(AuditReason.INSUFFICIENT_FUNDS, "Sender has insufficient funds.");
        }
        if (MAX_BALANCE.subtract(receiver.getBalance()).compareTo(amount) < 0) {
            throw new TransferConflictException(
                    AuditReason.RECEIVER_BALANCE_LIMIT, "Receiver balance would exceed the supported maximum.");
        }

        sender.debit(amount);
        receiver.credit(amount);
        PaymentTransaction payment = new PaymentTransaction(senderId, receiverId, amount, request.currency());
        TransferResponse saved = toResponse(payments.saveAndFlush(payment));
        audit.transferRequested(request, correlationId, saved.reference());
        audit.transferCompleted(request, correlationId, saved.reference());
        return saved;
    }

    public TransferResponse get(UUID reference) {
        return payments.findByReference(reference.toString())
                .map(this::toResponse)
                .orElseThrow(TransferNotFoundException::new);
    }

    public List<TransferResponse> list() {
        return payments.findAll(Sort.by("id")).stream().map(this::toResponse).toList();
    }

    private Account lockAccount(long id) {
        return accounts.findByIdForUpdate(id).orElseThrow(() -> new AccountNotFoundException(id));
    }

    private void validateCurrency(String currency, Account sender, Account receiver) {
        if (!sender.getCurrency().equals(currency) || !receiver.getCurrency().equals(currency)) {
            throw new InvalidTransferException(AuditReason.CURRENCY_MISMATCH, "Transfer currency must match both account currencies.");
        }
    }

    private TransferResponse toResponse(PaymentTransaction payment) {
        return new TransferResponse(
                payment.getReference(), payment.getSenderAccountId(), payment.getReceiverAccountId(),
                payment.getAmount(), payment.getCurrency(), payment.getStatus(), payment.getCreatedAt()
        );
    }
}
