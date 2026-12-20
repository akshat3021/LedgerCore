# Transaction lifecycle, guarantees and risk register

**Phase 2A scope:** Spring-managed internal funding and transfers call the V2/V3 database seal; idempotency, reconciliation jobs, outbox and authorization below remain design targets. No business HTTP routes exist.

A funding transaction cannot commit without a sealed journal, and seal validates exactly two equal, correctly directed postings. The documented database lock order and atomically updated projections apply to both FUND and TRANSFER. Rollback reverts the seal, postings and projections together. Ordinary direct DML on immutable ledger history is rejected; privileged schema owners can override controls. See ARCHITECTURE.md and docs/TEST_REPORT.md for scope and evidence.

## Funding service lifecycle (implemented)
Account creation is an INSERT with a trigger-generated zero projection. Funding validation is in Java; the transaction boundary spans all JDBC statements and the seal's balance updates. The Java read of account metadata does not replace PostgreSQL's lock/bound checks at seal. A single UPDATE RETURNING returns the sealed timestamp; no direct application-side projection UPDATE. A standalone service call commits through its Spring proxy; a participating service joins the caller's transaction and cannot promise independent durability. JDBC/commit failures propagate, allowing rollback of every write. There is no idempotency or retry; never automatically replay an ambiguous funding outcome. Only trusted internal callers exist.

## Transfer lifecycle (Phase 2A implemented)
Validate arguments and read account metadata, then insert TRANSFER, draft and two exact postings in one Spring transaction. At seal, PostgreSQL locks both account rows in UUID order using FOR NO KEY UPDATE, reads current balances, rejects insufficient funds (SQLSTATE P2001) or cap overflow, and applies source debit/destination credit in one transaction. A failed seal rolls back all earlier writes; the service maps only P2001 to InsufficientFundsException. Both accounts retain nonnegative balances, the reserve is unchanged, and the independent view agrees with projections. The default transaction isolation is PostgreSQL READ COMMITTED. No authorization, idempotency, retries or external calls. Joining a caller transaction makes a returned receipt provisional and may introduce multi-operation lock cycles.

## Transfer lifecycle with idempotency (Phase 2B plan)
1. Authenticate principal (Phase 4 before public exposure), authorize source ownership and operation, validate request shape, canonicalize versioned fields, then hash with SHA-256. Reject self-transfer, invalid currency, non-integer quantities or out-of-bounds amounts.
2. Start one Spring JDBC transaction at PostgreSQL READ COMMITTED. Insert idempotency claim using INSERT ... ON CONFLICT DO NOTHING on (principal_id, operation, key). Existing concurrent claims wait; after conflict, read committed row in a separate statement. Matching fingerprint returns recorded result; different fingerprint returns key-conflict without processing. Re-check current authorization for replay, including revoked access. Do not store sensitive fields or use raw keys in logs.
3. Lock both account rows in PostgreSQL UUID order; execute locks in identical order for every writer (including funding/withdrawals/reversals); ensure balance, status and ownership mutation share the same locking protocol. Do not rely on Java's UUID ordering or process synchronization. Read authoritative balances after locks. Reject inactive accounts, insufficient funds and receiver cap overflow.
4. Insert financial transaction and balanced draft journal/postings; seal it to apply both balance projections through the database trigger; persist response/idempotency record; future outbox insert in the same transaction. Verify deferred constraints at commit. No external I/O within the lock scope.
5. Commit and return result. A stable business rejection after claim stores outcome without journal or balance effects; because a rejected seal aborts the SQL transaction, Phase 2B must establish a savepoint or equivalent safe boundary before attempting the write; retry returns same recorded rejection even if balance changes. Pre-claim validation/auth failures do not reserve key. Unexpected DB failure rolls back claim and ledger; client may retry same key. Ambiguous commit response must be resolved with same key. Record success and rejection metrics only as accurately defined. No exactly-once network delivery claim.

Deadlock SQLSTATE 40P01 and serialization failure 40001: bounded retry at operation boundary outside aborted transaction, jitter and capped attempts (proposed max 3); emit infrastructure error when exhausted; never retry arbitrary exceptions. Lock and statement timeouts and retry classifications must be tested. Account lock ordering avoids typical opposite-direction deadlocks; do not promise all database deadlocks are impossible. External FK/DDL locks also matter.

## Reconciliation (Phase 3)
Read an independent repeatable-read snapshot, compute journal debit and credit sums and counts from postings, rederive balances per account normal side, compare reserve and summed user liabilities, validate journal/transaction/reversal linkage. Report evidence by immutable ID with expected/actual values, snapshot time and severity. Never repair automatically. Alert on failure; stop/contain writes if safety compromised per future operational policy.

## Outbox (Phase 4)
Same committed transaction creates durable event with stable event ID. A small polling worker claims limited batches (e.g. SKIP LOCKED and durable leases), delivers outside DB lock, records result, retries with bounded backoff, retains terminal failures. Crash after delivery before acknowledgement can duplicate; consumers deduplicate by event ID. No broker initially, no fictional throughput.

## Risk register
| Risk | Mitigation / verification |
|---|---|
| Concurrent overspend or lost update | row locks, locked reads, 100-client test and check sum |
| Unbalanced or partial posting | deferred journal validation + injected rollback and direct SQL invalid commit test |
| Duplicate retries or key poisoning | scoped unique constraint, canonical hash, same-key concurrency and restart tests |
| Arithmetic overflow / coercion | integer JSON shape, bounded operation/balance, checked arithmetic, NUMERIC aggregate |
| Deadlocks / slow locks | canonical DB order, short transactions, bounded retries, separate business vs infrastructure metrics |
| Unauthorized account access | owner checks for transfer/replay/history, separate admin roles, negative tests, no public operations before Phase 4 |
| Mutable history or DB compromise | seal journals, privilege separation, migration role, backups; privileged compromise not prevented by app |
| Secrets / excessive request sizes | env-only credentials, redacted logs, cap payloads and demo workloads, no real PII |
| Ledger/projection drift | independent snapshot reconciliation, never hide discrepancies |
| Downtime / ambiguity | durable idempotency, rollback tests and committed restart replay |
| Unbounded outbox | leases, attempt caps, observability and recovery tests |
| Public demo abuse | per-user sandbox, admin isolation, rate limiting, bounded workloads, no real financial access |
