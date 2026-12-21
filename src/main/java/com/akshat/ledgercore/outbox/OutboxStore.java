package com.akshat.ledgercore.outbox;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Every claim, local delivery and acknowledgement has its own short transaction. */
@Repository
public class OutboxStore {
    record Claim(UUID eventId, UUID token, int attempt) {}

    private final JdbcTemplate jdbc;

    public OutboxStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public Optional<Claim> claim() {
        // If a final attempt died after recording the receipt, recover it as delivered.
        // Otherwise preserve a terminal failure. Lock at most ten expired rows.
        var exhausted = jdbc.queryForList("""
                SELECT event_id FROM outbox_event
                WHERE state='IN_FLIGHT' AND attempts=5 AND lease_until<=statement_timestamp()
                ORDER BY lease_until,event_id LIMIT 10 FOR UPDATE SKIP LOCKED
                """,UUID.class);
        // A new READ COMMITTED statement after locking observes any receipt
        // committed just before the lock was acquired.
        for (UUID id : exhausted) {
            jdbc.update("""
                    UPDATE outbox_event e SET
                        state=CASE WHEN EXISTS (SELECT 1 FROM outbox_receipt r WHERE r.event_id=e.event_id)
                            THEN 'DELIVERED' ELSE 'DEAD' END,
                        last_error=CASE WHEN EXISTS (SELECT 1 FROM outbox_receipt r WHERE r.event_id=e.event_id)
                            THEN NULL ELSE 'LEASE_EXHAUSTED' END,
                        finished_at=clock_timestamp(),lease_token=NULL,lease_until=NULL
                    WHERE event_id=?
                    """,id);
        }

        UUID token = UUID.randomUUID();
        return jdbc.query("""
                WITH candidate AS (
                    SELECT event_id FROM outbox_event
                    WHERE attempts<5 AND (
                        (state='PENDING' AND available_at<=statement_timestamp()) OR
                        (state='IN_FLIGHT' AND lease_until<=statement_timestamp()))
                    ORDER BY CASE WHEN state='PENDING' THEN available_at ELSE lease_until END,event_id
                    LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE outbox_event e SET state='IN_FLIGHT',attempts=e.attempts+1,
                    lease_token=?,lease_until=clock_timestamp()+interval '30 seconds'
                FROM candidate c WHERE e.event_id=c.event_id
                RETURNING e.event_id,e.attempts
                """, (rs,n) -> new Claim(rs.getObject("event_id",UUID.class),token,rs.getInt("attempts")),token)
                .stream().findFirst();
    }

    /** Local sink only. Hold the queue row lock briefly while recording a deduplicated receipt. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public boolean deliver(Claim claim) {
        var rows = jdbc.queryForList("""
                SELECT event_id FROM outbox_event WHERE event_id=? AND state='IN_FLIGHT'
                    AND lease_token=? AND lease_until>clock_timestamp() FOR NO KEY UPDATE
                """,UUID.class,claim.eventId(),claim.token());
        if (rows.isEmpty()) return false;
        jdbc.update("""
                INSERT INTO outbox_receipt(event_id) VALUES (?) ON CONFLICT (event_id) DO NOTHING
                """,claim.eventId());
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public boolean acknowledge(Claim claim) {
        return jdbc.update("""
                UPDATE outbox_event SET state='DELIVERED',finished_at=clock_timestamp(),
                    lease_token=NULL,lease_until=NULL,last_error=NULL
                WHERE event_id=? AND state='IN_FLIGHT' AND lease_token=? AND lease_until>clock_timestamp()
                    AND EXISTS (SELECT 1 FROM outbox_receipt r WHERE r.event_id=outbox_event.event_id)
                """,claim.eventId(),claim.token()) == 1;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public boolean fail(Claim claim) {
        // An ambiguous local delivery may have committed. Resolve from durable receipt first.
        // Attempt 1..4 backoff is 1,2,4,8 seconds; final failure is retained.
        return jdbc.update("""
                UPDATE outbox_event e SET
                    state=CASE WHEN EXISTS (SELECT 1 FROM outbox_receipt r WHERE r.event_id=e.event_id)
                        THEN 'DELIVERED' WHEN attempts=5 THEN 'DEAD' ELSE 'PENDING' END,
                    finished_at=CASE WHEN attempts=5 OR EXISTS
                        (SELECT 1 FROM outbox_receipt r WHERE r.event_id=e.event_id)
                        THEN clock_timestamp() ELSE NULL END,
                    last_error=CASE WHEN EXISTS (SELECT 1 FROM outbox_receipt r WHERE r.event_id=e.event_id)
                        THEN NULL ELSE 'DELIVERY_FAILED' END,
                    available_at=clock_timestamp()+((1 << (attempts-1)) * interval '1 second'),
                    lease_token=NULL,lease_until=NULL
                WHERE event_id=? AND state='IN_FLIGHT' AND lease_token=? AND lease_until>clock_timestamp()
                """,claim.eventId(),claim.token()) == 1;
    }
}
