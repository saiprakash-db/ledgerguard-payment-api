package com.ledgerguard.exception;

import com.ledgerguard.entity.AuditReason;

public class TransferConflictException extends RuntimeException {

    private final AuditReason reason;

    public TransferConflictException(AuditReason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public AuditReason getReason() {
        return reason;
    }
}
