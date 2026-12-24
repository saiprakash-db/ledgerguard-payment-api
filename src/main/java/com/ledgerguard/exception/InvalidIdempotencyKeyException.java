package com.ledgerguard.exception;

public class InvalidIdempotencyKeyException extends RuntimeException {

    public InvalidIdempotencyKeyException() {
        super("Idempotency-Key must contain 1 to 64 ASCII letters, digits, dots, underscores, or hyphens.");
    }
}
