package com.akshat.ledgercore.ledger;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class FundingRepository {
    private final JdbcTemplate jdbc;

    FundingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Caller owns the transaction. V2 rejects committing an unfinished journal. */
    FundingReceipt post(UUID reserveId, UUID destinationId, UUID actorId, String currency, long amount) {
        UUID transactionId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();
        requireRows(jdbc.update("""
                INSERT INTO financial_transaction
                    (id, kind, currency_code, amount_minor, source_account_id, destination_account_id, actor_id)
                VALUES (?, 'FUND', ?, ?, ?, ?, ?)
                """, transactionId, currency, amount, reserveId, destinationId, actorId), 1);

        requireRows(jdbc.update("""
                INSERT INTO journal(id, transaction_id, currency_code) VALUES (?, ?, ?)
                """, journalId, transactionId, currency), 1);

        requireRows(jdbc.update("""
                INSERT INTO posting(id, journal_id, account_id, currency_code, direction, amount_minor)
                VALUES (?, ?, ?, ?, 'DEBIT', ?), (?, ?, ?, ?, 'CREDIT', ?)
                """, UUID.randomUUID(), journalId, reserveId, currency, amount,
                UUID.randomUUID(), journalId, destinationId, currency, amount), 2);

        // The seal validates the exact template, locks account rows and applies
        // both projections. There must be no independent Java balance UPDATE.
        Instant postedAt = jdbc.queryForObject("""
                UPDATE journal SET state = 'POSTED' WHERE id = ? AND state = 'DRAFT'
                RETURNING posted_at
                """, (rs, rowNum) -> rs.getObject("posted_at", OffsetDateTime.class).toInstant(), journalId);

        return new FundingReceipt(transactionId, journalId, reserveId, destinationId, actorId, currency, amount, postedAt);
    }

    private static void requireRows(int affected, int expected) {
        if (affected != expected) throw new IllegalStateException("Unexpected funding write count");
    }
}
