package com.akshat.ledgercore.ledger;

import java.time.Instant;
import java.util.UUID;

/** Replay returns the same immutable outcome, never a current balance snapshot. */
public sealed interface IdempotentResult permits IdempotentResult.Posted, IdempotentResult.Rejected {
    record Posted(UUID transactionId, UUID journalId, UUID sourceAccountId, UUID destinationAccountId,
                  UUID actorId, String currency, long amountMinor, Instant postedAt, UUID reversalOf) implements IdempotentResult {}
    record Rejected(Reason reason) implements IdempotentResult {}
    enum Reason { INSUFFICIENT_FUNDS, BALANCE_LIMIT, ALREADY_REVERSED }
}
