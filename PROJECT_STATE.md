# LedgerCore — project state

Owner: Akshat Aswal | Checkpoint date: 2026-12-21 | Version: 0.1.0-SNAPSHOT

## Current phase
**PHASE_3B_AWAITING_OWNER_VERIFICATION.** Phase 3A accepted: owner's Windows full verify on 2026-12-21 showed 119 PostgreSQL integration cases, zero failures/errors/skips and BUILD SUCCESS (9:11). GitHub Actions #13 (main) and #14 (phase-3a) green at `d5247c5699ee77467ea9fa6d7bb644c8d05c6c3c`. Phase 3B developed on that exact tag/commit, no Phase 3B commit or push performed.

## Implemented
- Java 21 release target (build JDK 21–25), Spring Boot 3.5.16, Maven 3.9.11, PostgreSQL 17. V1–V5, write path, Maven and CI unchanged.
- Account creation, sealed simulated FUND, TRANSFER and full compensating REVERSAL with database-managed balance projections, UUID-ordered locks, immutable posted history and deferred commit validation. Reversal unique original reference and current recipient balance check.
- V4/V5 durable idempotency: actor/operation/key scope, canonical SHA-256 fingerprint, immutable terminal success/rejection, sealed transaction link and deferred pending-claim guard. Keyed funding, transfer and reversal with nested JDBC savepoint; unexpected errors roll back claim.
- Phase 3B: internal on-demand independent reconciliation using a separate READ ONLY REPEATABLE READ transaction. Derives balances from postings (not projection or derived view); checks projection/ledger disagreement, reserve/claims, journal/transaction templates, reversal and idempotency links. Returns snapshot timestamp, checked counts and critical discrepancy evidence. No data is modified, no automatic repair.
- Reliability workload: 100 distinct competing requests, durable replays, 100 identical requests, real PostgreSQL lock timeout and rollback/retry. Bound four workers, pool 4; not a 100-active-client benchmark.
- Only health HTTP endpoint; no real money or public financial endpoints.

## Phase 3B gate
- [x] Independent audit, fault-injection detection with rollback, stable snapshot under concurrent commit.
- [x] 100-request correctness workloads; SQLSTATE 55P03 remains infrastructure failure and same-key retry succeeds.
- [x] Final revised four-worker full verification: 169/169 (40 unit, 129 PostgreSQL), V5 unchanged.
- [x] Fresh installation: 169/169 with original harness; final full rerun 169/169 with revised harness; restricted runtime final 6/6 and nine privilege denials. Initial pool timeout documented.
- [ ] Owner Windows and hosted CI, then commit/tag checkpoint.

## Decisions and limitations
Report is in-memory/on-demand; no audit persistence, scheduler, operator alert or automatic repair/shutdown. All discrepancies are critical within the checked invariants, not proof against coordinated privileged tampering. Full scans/unbounded findings fit the bounded simulator. Standalone reconciliation avoids REQUIRES_NEW pool starvation in nested calls. Actor UUIDs are trusted metadata, not authorization. No automatic retry, partial/funding reversal, public business API, load benchmark or production security claim. Existing keys do not expire; legacy unkeyed funding/transfer remain. Caller-owned transactions make write receipts provisional and can introduce lock cycles. Privileged owners can override database guards. Fault-injection tests require the non-production migration owner, temporarily disable specific triggers only in rollback-only transactions. Use only disposable ledgercore_test. Sandbox Java lacks ct.sym: compiler source/target fallback; normal release build pending Windows/CI.

## Next proposed task (not started)
Phase 4 — security and events: agree separately on authenticated ownership boundaries and administrative operations before exposing any financial HTTP route, transactional outbox/recovery and actual telemetry. No automatic phase advance.
