# Transaction lifecycle, guarantees and risk register

**Phase 4B scope:** Spring-managed keyed funding, transfers and reversals use durable idempotency and the database seal; on-demand reconciliation is implemented; authenticated ownership and admin boundaries are implemented; transactional enqueue, opt-in local receipt worker and operational metrics are implemented.

A funding transaction cannot commit without a sealed journal, and seal validates exactly two equal, correctly directed postings. The documented database lock order and atomically updated projections apply to both FUND and TRANSFER. Rollback reverts the seal, postings and projections together. Ordinary direct DML on immutable ledger history is rejected; privileged schema owners can override controls. See ARCHITECTURE.md and docs/TEST_REPORT.md for scope and evidence.

## Funding service lifecycle (implemented)
Account creation is an INSERT with a trigger-generated zero projection. Funding validation is in Java; the transaction boundary spans all JDBC statements and the seal's balance updates. The Java read of account metadata does not replace PostgreSQL's lock/bound checks at seal. A single UPDATE RETURNING returns the sealed timestamp; no direct application-side projection UPDATE. A standalone service call commits through its Spring proxy; a participating service joins the caller's transaction and cannot promise independent durability. JDBC/commit failures propagate, allowing rollback of every write. Legacy unkeyed calls do not deduplicate; use the keyed service for replay. Never automatically replay an ambiguous unkeyed outcome. Legacy unkeyed callers remain trusted and internal.

## Transfer lifecycle (Phase 2A implemented)
Validate arguments and read account metadata, then insert TRANSFER, draft and two exact postings in one Spring transaction. At seal, PostgreSQL locks both account rows in UUID order using FOR NO KEY UPDATE, reads current balances, rejects insufficient funds (SQLSTATE P2001) or cap overflow, and applies source debit/destination credit in one transaction. A failed seal rolls back all earlier writes; the service maps only P2001 to InsufficientFundsException. Both accounts retain nonnegative balances, the reserve is unchanged, and the independent view agrees with projections. The default transaction isolation is PostgreSQL READ COMMITTED. Internal transfer service trusts the caller; Phase 4A authorizes at the API boundary. No automatic retries or external calls. Unkeyed transfer calls are intentionally not deduplicated. Joining a caller transaction makes a returned receipt provisional and may introduce multi-operation lock cycles.

## Keyed funding and transfer lifecycle (Phase 2B implemented)
1. Validate key syntax, operation arguments and account metadata. For HTTP, authenticate and authorize every request including replay before calling the keyed service; actor UUID is derived from the authenticated principal. Hash versioned canonical immutable facts, not JSON ordering or current balances.
2. In one READ COMMITTED transaction, INSERT claim ON CONFLICT DO NOTHING on (actor_id, operation, request_key). A conflicting claim waits for commit or rollback. A separate SELECT sees the committed winner. Matching hash returns its immutable outcome; a different hash raises conflict. A pending claim cannot commit.
3. For the winning claim, create a JDBC savepoint. Insert journal and postings and seal through the existing locked DB path. If P2001 (insufficient funds) or P2002 (balance limit), rollback to that savepoint, leaving the claim, and store a deterministic rejection without transaction history. Never fold arbitrary SQL constraints, deadlocks or connection failures into business rejections.
4. Complete claim with a unique sealed transaction reference verified against actor, operation and canonical fingerprint, or rejection reason. DB guards enforce one terminal transition and prevent mutation/deletion. The first response and replay are reconstructed from committed immutable facts.
5. Commit. Unexpected failures, caller rollback or deferred commit failure remove the claim and ledger writes. Matching retries return the same rejection even if balances change; a new decision requires a new key. Keys are retained indefinitely for this simulated system. No exactly-once network delivery claim. Caller-composed transactions use the caller isolation and are provisional until commit; use standalone READ COMMITTED calls for normal request handling.

Deadlock SQLSTATE 40P01 and serialization failure 40001: bounded retry at operation boundary outside aborted transaction, jitter and capped attempts (proposed max 3); emit infrastructure error when exhausted; never retry arbitrary exceptions. Lock and statement timeouts and retry classifications must be tested. Account lock ordering avoids typical opposite-direction deadlocks; do not promise all database deadlocks are impossible. External FK/DDL locks also matter.

## Reversal lifecycle (Phase 3A implemented)
A keyed reversal validates its original sealed transfer, derives swapped accounts and the exact original amount/currency, then claims the scoped key with the original UUID appended to its fingerprint. V5 requires a unique original link and exact matching template at seal. An insert conflicting on that link waits for the other transaction; only that conflict maps to ALREADY_REVERSED. All other unexpected SQL errors propagate. The savepoint removes failed writes and releases the link on insufficient funds or balance limit; a new key can retry after conditions change. The original journal/postings never change. Reversal versus transfer uses the same locked balance checks; reserve and total user claims are unchanged. No partial reversal or reversal of funding/reversal, only ADMIN may initiate HTTP reversal.

## Reconciliation (Phase 3B)
The internal service opens a separate read-only REPEATABLE READ snapshot. Independent SQL derives normal balances from posted entries, checks missing/mismatched projections, reserve count and claims, journal/posting/transaction templates, reversal links and terminal idempotency outcomes. Evidence includes snapshot time, checked counts and each discrepancy's code, subject, expected/actual facts. All discrepancies are critical. Failure to read the database propagates rather than claiming consistency. No silent repair, persisted report, scheduler or automatic write shutdown; future operator policy must handle alerts and containment.

The reliability suite submits 100 distinct spends against available funds for exactly 50, verifies durable responses on replay, and submits 100 identical requests for one receipt. The four worker threads share the default four-connection pool. A real row lock timeout (55P03) must propagate, roll back the claim and permit the same key to succeed after release. No automatic retry or benchmark claim; other infrastructure classes and capacity tests remain separate release work.

## Outbox (Phase 4B)
V7 inserts a stable event for each sealed journal within the same transaction. Rollback, rejection and replay semantics are unchanged. Claims commit independently with 30-second DB-clock leases and fresh fencing tokens. Receipt insertion is a separate transaction and deduplicates by event ID. Acknowledgement checks the current unexpired token and receipt. Failure retries up to five attempts with bounded backoff; expired fifth attempts resolve from receipt or retain DEAD. Outbox failures after financial commit never reverse the ledger. Only the local receipt sink is implemented; no exactly-once network delivery or ordering guarantee. See [OUTBOX.md](OUTBOX.md).

## Risk register
| Risk | Mitigation / verification |
|---|---|
| Concurrent overspend or lost update | row locks, locked reads, 100-client test and check sum |
| Unbalanced or partial posting | deferred journal validation + injected rollback and direct SQL invalid commit test |
| Duplicate retries or key poisoning | scoped unique constraint, canonical hash, same-key concurrency and restart tests |
| Arithmetic overflow / coercion | integer JSON shape, bounded operation/balance, checked arithmetic, NUMERIC aggregate |
| Deadlocks / slow locks | canonical DB order, short transactions, bounded retries, separate business vs infrastructure metrics |
| Unauthorized account access | Phase 4A owner checks for transfer/replay/history, disjoint admin role, negative HTTP tests; no public deployment yet |
| Mutable history or DB compromise | seal journals, privilege separation, migration role, backups; privileged compromise not prevented by app |
| Secrets / excessive request sizes | env-only credentials, redacted logs, cap payloads and demo workloads, no real PII |
| Ledger/projection drift | independent snapshot reconciliation, never hide discrepancies |
| Downtime / ambiguity | durable idempotency, rollback tests and committed restart replay |
| Unbounded outbox | leases, attempt caps, observability and recovery tests |
| Public demo abuse | per-user sandbox, admin isolation, rate limiting, bounded workloads, no real financial access |
