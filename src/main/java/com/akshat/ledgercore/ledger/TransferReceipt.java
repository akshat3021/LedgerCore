package com.akshat.ledgercore.ledger;

import java.time.Instant;
import java.util.UUID;

/** Immutable facts of a sealed simulated user-to-user transfer. */
public record TransferReceipt(
        UUID transactionId,
        UUID journalId,
        UUID sourceAccountId,
        UUID destinationAccountId,
        UUID actorId,
        String currency,
        long amountMinor,
        Instant postedAt
) {}
