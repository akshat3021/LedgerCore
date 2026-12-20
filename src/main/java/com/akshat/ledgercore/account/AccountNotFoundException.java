package com.akshat.ledgercore.account;

import java.util.UUID;

/** Internal domain error; a future authorized API must not leak other owners' accounts. */
public final class AccountNotFoundException extends RuntimeException {
    public AccountNotFoundException(UUID accountId) {
        super("Account not found: " + accountId);
    }
}
