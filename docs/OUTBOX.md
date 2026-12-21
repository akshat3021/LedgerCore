# Transactional outbox (Phase 4B)

## Contract

One logical `ledger.transaction.posted.v1` event per posted FUND, TRANSFER or REVERSAL. The event ID is the financial transaction UUID; the payload is a durable reference to the immutable transaction/journal, not a mutable balance snapshot. The V7 journal AFTER UPDATE trigger inserts the event in the same transaction as posting and projection changes, even for raw SQL and the non-keyed trusted services. A rollback (including deferred commit error) rolls back the event. Rejected writes and idempotency replays do not create an event; account creation alone does not enqueue financial events. Upgrade V7 inserts one PENDING event for all preexisting posted journals, preserving their original occurred-at; queued-at is migration time. The local database sink has no external side effect from replaying this history.

## Dispatch

Worker is **off by default** for native development (enabled in the optional Phase 7 local Compose demo), but enqueue always operates. To run the local simulation, set `LEDGER_OUTBOX_ENABLED=true` in the app shell before startup. Tests force the schedule off and exercise the store/dispatcher directly.

1. Every one second after the preceding poll finishes, process at most ten claims. Claim selects due PENDING or expired IN_FLIGHT with fewer than five attempts; use PostgreSQL `FOR UPDATE SKIP LOCKED`, then set a fresh random token, 30-second lease and increment attempts in one short committed transaction. A claim is not a guarantee of external delivery.
2. In a separate local delivery transaction, lock the queue row briefly, verify the still-current unexpired lease, and insert the local `outbox_receipt` keyed by event ID, ON CONFLICT DO NOTHING. This records consumption only in PostgreSQL; it does not send HTTP, publish to Kafka, send an email, or touch real funds.
3. In a further transaction, acknowledge only the same unexpired token with a durable receipt. If delivery failed, check the receipt first for an ambiguous committed delivery; otherwise schedule 1, 2, 4 or 8 seconds of database-clock backoff after attempts 1–4. Attempt 5 becomes DEAD. DB outages or ack errors may leave a lease; expiration makes it reclaimable.
4. Expired fifth attempts resolve after locking the queue row: receipt exists -> DELIVERED; otherwise DEAD with LEASE_EXHAUSTED. Recovery scans at most ten such rows per claim call. A paused old worker cannot use its stale token after recovery. Receipt idempotency means reclaims after a receipt commit do not duplicate the local record.

```mermaid
stateDiagram-v2
    [*] --> PENDING: posted journal commits
    PENDING --> IN_FLIGHT: due / claim
    IN_FLIGHT --> IN_FLIGHT: expired / new token
    IN_FLIGHT --> PENDING: failure / bounded backoff
    IN_FLIGHT --> DELIVERED: receipt + ack or recovery
    IN_FLIGHT --> DEAD: exhausted without receipt
```

No network-I/O transaction coupling, global FIFO, exactly-once external delivery, external broker, automatic dead-letter replay, retention/compaction, event ordering per account, or throughput claim. The local sink is deliberately a durable receipt, not a full event-driven application. Terminal failures are inspectable; manual redrive policy is deferred. On upgrade, all history is eligible for this local consumer, not for an external publisher. The runtime role is trusted to implement the queue protocol; column-level grants and guards protect immutable identities but are not an end-user authorization boundary. Owner can alter DDL. Use the dedicated test database for the rollback-only and DDL injection cases.

## Observability

Admin bearer only:

- `GET /api/v1/admin/outbox`: single DB statement snapshot of pending, in-flight, delivered, dead, receipts, expired leases, retry-pending and oldest unfinished queue age in seconds. Receipt count can lead delivered count during the receipt/ack gap. Oldest unfinished includes backoff and leased events, not just due events; 0 for no unfinished events. Snapshot worker fields report scheduling enabled and this JVM's measured polls, accumulated poll milliseconds, infrastructure failures, delivery failures and stale claims. JVM counters reset on restart; DB counts survive.
- `GET /api/v1/admin/outbox/events?limit=50`: latest queued event metadata (1–100), kind and original event time, queue status, attempts, available/finished time and stable last error code; no lease tokens or raw exception details. This is a bounded recent view, not exhaustive pagination or forensic audit.

Public health stays minimal; no unauthenticated metrics or mutating admin worker API. Reconciliation remains an independent accounting report, not an outbox liveness check. Treat nonzero DEAD, aging backlog, or infrastructure failures as investigation signals, not a claim that a financial write failed.
