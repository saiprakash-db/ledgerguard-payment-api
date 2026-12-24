package com.ledgerguard.exception;

public class TransferNotFoundException extends RuntimeException {

    public TransferNotFoundException() {
        super("Transfer was not found.");
    }
}
