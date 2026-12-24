package com.ledgerguard.exception;

public class IdempotencyConflictException extends RuntimeException {

    public IdempotencyConflictException() {
        super("This Idempotency-Key is already associated with a different transfer request.");
    }
}
