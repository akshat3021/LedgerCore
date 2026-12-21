package com.akshat.ledgercore.ledger;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class LedgerRepository {
    private final JdbcTemplate jdbc;

    LedgerRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    enum Kind { FUND, TRANSFER, REVERSAL }

    record PostedJournal(UUID transactionId, UUID journalId, Instant postedAt) {}

    // An original sealed TRANSFER is immutable. Do not precheck reversal
    // existence here: matching-key replays must remain eligible for lookup.
    LedgerRequest reversal(UUID originalId, UUID actorId) {
        if (originalId == null || actorId == null) {
            throw new IllegalArgumentException("Original transaction and actor IDs are required");
        }
        var originals = jdbc.query("""
                SELECT tx.source_account_id,tx.destination_account_id,tx.currency_code,tx.amount_minor
                FROM financial_transaction tx JOIN journal j ON j.transaction_id=tx.id
                WHERE tx.id=? AND tx.kind='TRANSFER' AND j.state='POSTED'
                """, (rs, n) -> new LedgerRequest(Kind.REVERSAL,
                        rs.getObject("destination_account_id", UUID.class), rs.getObject("source_account_id", UUID.class),
                        actorId, rs.getString("currency_code"), rs.getLong("amount_minor"), originalId), originalId);
        if (originals.isEmpty()) throw new IllegalArgumentException("Original must reference a posted transfer");
        return originals.getFirst();
    }

    static final class AlreadyReversed extends RuntimeException {}

    /** Caller owns the transaction. The database rejects unfinished journals. */
    PostedJournal post(LedgerRequest request) {
        Kind kind = request.kind();
        UUID sourceId = request.sourceId(), destinationId = request.destinationId(), actorId = request.actorId();
        String currency = request.currency();
        long amount = request.amountMinor();
        UUID transactionId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO financial_transaction
                    (id, kind, currency_code, amount_minor, source_account_id, destination_account_id, actor_id, reversal_of)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (reversal_of) DO NOTHING
                """, transactionId, kind.name(), currency, amount, sourceId, destinationId, actorId, request.reversalOf());
        // Only the original-link unique constraint is a duplicate reversal.
        // A conflicting transaction that rolls back leaves the link available.
        if (inserted == 0 && kind == Kind.REVERSAL) throw new AlreadyReversed();
        requireRows(inserted, 1);

        requireRows(jdbc.update("""
                INSERT INTO journal(id, transaction_id, currency_code) VALUES (?, ?, ?)
                """, journalId, transactionId, currency), 1);

        requireRows(jdbc.update("""
                INSERT INTO posting(id, journal_id, account_id, currency_code, direction, amount_minor)
                VALUES (?, ?, ?, ?, 'DEBIT', ?), (?, ?, ?, ?, 'CREDIT', ?)
                """, UUID.randomUUID(), journalId, sourceId, currency, amount,
                UUID.randomUUID(), journalId, destinationId, currency, amount), 2);

        // The seal validates the exact template, locks account rows and applies
        // both projections. There must be no independent Java balance UPDATE.
        Instant postedAt = jdbc.queryForObject("""
                UPDATE journal SET state = 'POSTED' WHERE id = ? AND state = 'DRAFT'
                RETURNING posted_at
                """, (rs, rowNum) -> rs.getObject("posted_at", OffsetDateTime.class).toInstant(), journalId);

        return new PostedJournal(transactionId, journalId, postedAt);
    }

    private static void requireRows(int affected, int expected) {
        if (affected != expected) throw new IllegalStateException("Unexpected ledger write count");
    }
}
