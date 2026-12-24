package com.ledgerguard.entity;

public enum AuditEventType {
    ACCOUNT_CREATED("SUCCESS"),
    TRANSFER_REQUESTED("REQUESTED"),
    TRANSFER_COMPLETED("SUCCESS"),
    TRANSFER_REJECTED("REJECTED"),
    TRANSFER_ROLLED_BACK("ROLLED_BACK"),
    TRANSFER_OUTCOME_UNKNOWN("UNKNOWN"),
    IDEMPOTENCY_REPLAYED("REPLAYED"),
    IDEMPOTENCY_CONFLICT("CONFLICT");

    private final String outcome;

    AuditEventType(String outcome) {
        this.outcome = outcome;
    }

    public String outcome() {
        return outcome;
    }
}
