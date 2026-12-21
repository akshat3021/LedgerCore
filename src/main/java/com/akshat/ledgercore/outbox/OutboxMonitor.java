package com.akshat.ledgercore.outbox;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class OutboxMonitor {
    public record Queue(long pending,long inFlight,long delivered,long dead,long receipts,
                        long expiredLeases,long retryPending,long oldestUnfinishedSeconds) {}
    public record Worker(boolean enabled,long polls,double totalPollMillis,long infrastructureFailures,
                         long deliveryFailures,long staleClaims) {}
    public record Snapshot(Instant observedAt,Queue queue,Worker worker) {}
    public record Event(UUID eventId,String kind,Instant occurredAt,Instant queuedAt,String state,
                        int attempts,Instant availableAt,Instant finishedAt,String lastError) {}

    private final JdbcTemplate jdbc;
    private final MeterRegistry meters;
    private final boolean enabled;

    public OutboxMonitor(JdbcTemplate jdbc,MeterRegistry meters,
                         @Value("${ledger.outbox.enabled:false}") boolean enabled) {
        this.jdbc=jdbc; this.meters=meters; this.enabled=enabled;
    }

    public Snapshot snapshot() {
        return jdbc.queryForObject("""
                SELECT statement_timestamp() AS observed_at,
                    count(*) FILTER (WHERE state='PENDING') AS pending,
                    count(*) FILTER (WHERE state='IN_FLIGHT') AS in_flight,
                    count(*) FILTER (WHERE state='DELIVERED') AS delivered,
                    count(*) FILTER (WHERE state='DEAD') AS dead,
                    (SELECT count(*) FROM outbox_receipt) AS receipts,
                    count(*) FILTER (WHERE state='IN_FLIGHT' AND lease_until<=statement_timestamp()) AS expired,
                    count(*) FILTER (WHERE state='PENDING' AND attempts>0) AS retry_pending,
                    COALESCE(GREATEST(0,floor(extract(epoch FROM statement_timestamp()-min(queued_at)
                        FILTER (WHERE state IN ('PENDING','IN_FLIGHT'))))),0)::bigint AS oldest_seconds
                FROM outbox_event
                """,(rs,n) -> {
            var queue=new Queue(rs.getLong("pending"),rs.getLong("in_flight"),rs.getLong("delivered"),
                    rs.getLong("dead"),rs.getLong("receipts"),rs.getLong("expired"),rs.getLong("retry_pending"),
                    rs.getLong("oldest_seconds"));
            var timer=meters.timer("ledgercore.outbox.poll");
            var worker=new Worker(enabled,timer.count(),timer.totalTime(TimeUnit.MILLISECONDS),
                    (long)meters.counter("ledgercore.outbox.infrastructure.failures").count(),
                    (long)meters.counter("ledgercore.outbox.delivery.failures").count(),
                    (long)meters.counter("ledgercore.outbox.stale.claims").count());
            return new Snapshot(rs.getObject("observed_at",OffsetDateTime.class).toInstant(),queue,worker);
        });
    }

    /** Bounded recent event metadata; no lease tokens, credentials or raw error messages. */
    public List<Event> recent(int limit) {
        if (limit<1 || limit>100) throw new IllegalArgumentException("Invalid event limit");
        return jdbc.query("""
                SELECT e.event_id,t.kind,e.occurred_at,e.queued_at,e.state,e.attempts,
                    e.available_at,e.finished_at,e.last_error
                FROM outbox_event e JOIN financial_transaction t ON t.id=e.event_id
                ORDER BY e.queued_at DESC,e.event_id DESC LIMIT ?
                """,(rs,n) -> {
            var finished=rs.getObject("finished_at",OffsetDateTime.class);
            return new Event(rs.getObject("event_id",UUID.class),rs.getString("kind"),
                    rs.getObject("occurred_at",OffsetDateTime.class).toInstant(),
                    rs.getObject("queued_at",OffsetDateTime.class).toInstant(),rs.getString("state"),rs.getInt("attempts"),
                    rs.getObject("available_at",OffsetDateTime.class).toInstant(),
                    finished==null?null:finished.toInstant(),rs.getString("last_error"));
        },limit);
    }
}
