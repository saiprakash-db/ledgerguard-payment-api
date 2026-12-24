package com.ledgerguard.exception;

public class DuplicateAccountNumberException extends RuntimeException {

    public DuplicateAccountNumberException() {
        super("An account with this account number already exists.");
    }
}
