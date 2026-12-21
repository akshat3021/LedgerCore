package com.akshat.ledgercore.reconciliation;

import java.time.Instant;
import java.util.List;

/** Evidence from a single committed database snapshot. Amounts are exact minor units. */
public record ReconciliationReport(Instant snapshotAt, long accountsChecked, long transactionsChecked,
                                   List<Discrepancy> discrepancies) {
    public ReconciliationReport {
        discrepancies = List.copyOf(discrepancies);
    }

    public boolean consistent() { return discrepancies.isEmpty(); }

    public enum Code {
        PROJECTION_MISMATCH, RESERVE_MISMATCH, JOURNAL_LINK, JOURNAL_TEMPLATE,
        TRANSACTION_TEMPLATE, REVERSAL_LINK, IDEMPOTENCY_OUTCOME
    }

    public record Discrepancy(Code code, String subject, String expected, String actual) {}
}
