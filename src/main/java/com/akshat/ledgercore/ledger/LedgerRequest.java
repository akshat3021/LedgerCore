package com.akshat.ledgercore.ledger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

import com.akshat.ledgercore.account.AccountService;
import com.akshat.ledgercore.account.AccountSnapshot;

/** Validated operation facts shared by keyed and legacy internal services. */
record LedgerRequest(LedgerRepository.Kind kind, UUID sourceId, UUID destinationId,
                     UUID actorId, String currency, long amountMinor, UUID reversalOf) {
    LedgerRequest(LedgerRepository.Kind kind, UUID sourceId, UUID destinationId,
                  UUID actorId, String currency, long amountMinor) {
        this(kind, sourceId, destinationId, actorId, currency, amountMinor, null);
    }

    static LedgerRequest fund(AccountService accounts, UUID destinationId, UUID actorId, String currency, long amount) {
        validate(destinationId, actorId, currency, amount);
        requireUser(accounts.getAccount(destinationId), currency);
        UUID reserve = accounts.getSystemReserve(currency).accountId();
        return new LedgerRequest(LedgerRepository.Kind.FUND, reserve, destinationId, actorId, currency, amount);
    }

    static LedgerRequest transfer(AccountService accounts, UUID sourceId, UUID destinationId, UUID actorId,
                                  String currency, long amount) {
        validate(destinationId, actorId, currency, amount);
        if (sourceId == null || sourceId.equals(destinationId)) {
            throw new IllegalArgumentException("Distinct source and destination IDs are required");
        }
        requireUser(accounts.getAccount(sourceId), currency);
        requireUser(accounts.getAccount(destinationId), currency);
        return new LedgerRequest(LedgerRepository.Kind.TRANSFER, sourceId, destinationId, actorId, currency, amount);
    }

    private static void validate(UUID destinationId, UUID actorId, String currency, long amount) {
        if (destinationId == null || actorId == null) {
            throw new IllegalArgumentException("Destination and actor IDs are required");
        }
        MonetaryPolicy.requireCurrency(currency);
        MonetaryPolicy.requireOperationAmount(amount);
    }

    private static void requireUser(AccountSnapshot account, String currency) {
        if (account.type() != AccountSnapshot.Type.USER_LIABILITY
                || !"ACTIVE".equals(account.status()) || !currency.equals(account.currency())) {
            throw new IllegalArgumentException("Operation requires active user accounts in the requested currency");
        }
    }

    byte[] fingerprint() {
        // All fields have unambiguous validated ASCII representations. This
        // versioned format is also checked by V4 on a successful ledger link.
        String canonical = "v1|" + kind + "|" + actorId + "|" + sourceId + "|" + destinationId
                + "|" + currency + "|" + amountMinor
                + (kind == LedgerRepository.Kind.REVERSAL ? "|" + reversalOf : "");
        try {
            return MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
