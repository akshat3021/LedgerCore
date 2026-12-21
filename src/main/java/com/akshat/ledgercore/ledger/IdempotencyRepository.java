package com.akshat.ledgercore.ledger;

import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class IdempotencyRepository {
    private final JdbcTemplate jdbc;

    IdempotencyRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    boolean claim(LedgerRequest request, String key, byte[] hash) {
        return jdbc.update("""
                INSERT INTO idempotency_record(actor_id,operation,request_key,request_hash)
                VALUES (?,?,?,?) ON CONFLICT (actor_id,operation,request_key) DO NOTHING
                """, request.actorId(), request.kind().name(), key, hash) == 1;
    }

    IdempotentResult read(LedgerRequest request, String key, byte[] hash) {
        // Separate statement at READ COMMITTED: a competing INSERT may have
        // waited on an uncommitted claim invisible to its original snapshot.
        return jdbc.queryForObject("""
                SELECT r.request_hash,r.status,r.rejection_code,tx.id AS transaction_id,
                       tx.source_account_id,tx.destination_account_id,tx.actor_id,tx.currency_code,
                       tx.amount_minor,tx.reversal_of,j.id AS journal_id,j.posted_at
                FROM idempotency_record r
                LEFT JOIN financial_transaction tx ON tx.id=r.transaction_id
                LEFT JOIN journal j ON j.transaction_id=tx.id AND j.state='POSTED'
                WHERE r.actor_id=? AND r.operation=? AND r.request_key=?
                """, (rs, n) -> {
                    if (!MessageDigest.isEqual(hash, rs.getBytes("request_hash"))) {
                        throw new IdempotencyConflictException();
                    }
                    return switch (rs.getString("status")) {
                        case "SUCCEEDED" -> new IdempotentResult.Posted(
                                rs.getObject("transaction_id", UUID.class), rs.getObject("journal_id", UUID.class),
                                rs.getObject("source_account_id", UUID.class), rs.getObject("destination_account_id", UUID.class),
                                rs.getObject("actor_id", UUID.class), rs.getString("currency_code"),
                                rs.getLong("amount_minor"), rs.getObject("posted_at", OffsetDateTime.class).toInstant(),
                                rs.getObject("reversal_of", UUID.class));
                        case "REJECTED" -> new IdempotentResult.Rejected(
                                IdempotentResult.Reason.valueOf(rs.getString("rejection_code")));
                        default -> throw new IllegalStateException("Idempotency claim has no terminal outcome");
                    };
                }, request.actorId(), request.kind().name(), key);
    }

    void complete(LedgerRequest request, String key, UUID transactionId, IdempotentResult.Reason rejection) {
        int changed = jdbc.update("""
                UPDATE idempotency_record SET status=?,transaction_id=?,rejection_code=?
                WHERE actor_id=? AND operation=? AND request_key=? AND status='PENDING'
                """, rejection == null ? "SUCCEEDED" : "REJECTED", transactionId,
                rejection == null ? null : rejection.name(), request.actorId(), request.kind().name(), key);
        if (changed != 1) throw new IllegalStateException("Idempotency completion did not update one claim");
    }
}
