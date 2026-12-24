package com.ledgerguard.exception;

import com.ledgerguard.entity.AuditReason;

public class InvalidTransferException extends RuntimeException {

    private final AuditReason reason;

    public InvalidTransferException(AuditReason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public AuditReason getReason() {
        return reason;
    }
}
