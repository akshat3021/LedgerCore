package com.akshat.ledgercore.ledger;

import java.time.Instant;
import java.util.UUID;

/** Identifiers and immutable facts of a sealed simulated FUND journal. */
public record FundingReceipt(
        UUID transactionId,
        UUID journalId,
        UUID sourceAccountId,
        UUID destinationAccountId,
        UUID actorId,
        String currency,
        long amountMinor,
        Instant postedAt
) {}
