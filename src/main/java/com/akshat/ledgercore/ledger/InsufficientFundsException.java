package com.akshat.ledgercore.ledger;

/** A transfer was rejected against the actual locked source balance. */
public final class InsufficientFundsException extends RuntimeException {
    InsufficientFundsException(Throwable cause) {
        super("Insufficient funds", cause);
    }
}
