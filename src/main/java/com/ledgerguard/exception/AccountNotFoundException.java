package com.ledgerguard.exception;

public class AccountNotFoundException extends RuntimeException {

    public AccountNotFoundException(long id) {
        super("Account " + id + " was not found.");
    }
}
