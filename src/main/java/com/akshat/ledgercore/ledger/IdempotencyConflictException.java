package com.akshat.ledgercore.ledger;

/** A scoped key already belongs to a different canonical request. */
public final class IdempotencyConflictException extends RuntimeException {
    IdempotencyConflictException() {
        super("Idempotency key already used for another request");
    }
}
