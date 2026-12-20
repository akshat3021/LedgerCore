package com.akshat.ledgercore.account;

import java.time.Instant;
import java.util.UUID;

/** Internal account metadata and its current normal balance in minor units. */
public record AccountSnapshot(
        UUID accountId,
        UUID ownerId,
        String currency,
        Type type,
        String status,
        long normalBalanceMinor,
        Instant createdAt
) {
    public enum Type {
        SYSTEM_RESERVE, USER_LIABILITY
    }
}
