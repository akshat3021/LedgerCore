# LedgerCore — project state

Owner: Akshat Aswal | Checkpoint date: 2026-12-20 | Version: 0.1.0-SNAPSHOT

## Current phase
**PHASE_2A_AWAITING_OWNER_VERIFICATION.** Phase 1B was accepted: owner Windows full verify screenshot showed 55 PostgreSQL integration cases, no failures/errors/skips and BUILD SUCCESS. GitHub Actions runs #7 (main) and #8 (phase-1b) passed at `ea5f685e1c46881bbb0d58e7ddbd34891c2a46be`. Phase 2A is implemented against that cloned baseline; no Phase 2A commit or push performed.

## Implemented
- Java 21 release target (build JDK 21–25), Spring Boot 3.5.16, Maven 3.9.11, PostgreSQL 17, Spring JDBC and Flyway. V1/V2 and build/CI configuration unchanged.
- V3 adds TRANSFER to the allowed transaction kinds and extends the existing seal and projection trigger; immutable history and deferred commit validation remain in force.
- FUND credits the user and debits the reserve; TRANSFER debits source liability and credits destination liability. The same PostgreSQL UUID-ordered account locks guard both kinds. Locked source balance sufficiency and bounds checked before sealing; reserve unchanged by transfers.
- Shared internal LedgerRepository orchestrates journals; account and funding APIs unchanged. TransferService validates inputs, commits atomically and maps only SQLSTATE P2001 to InsufficientFundsException. No direct Java projection updates.
- No business HTTP routes, real funds, idempotency, authorization, reversal or automatic retries.
- Sandbox full final fresh suite: **107/107** (28 unit, 79 PostgreSQL integration); earlier V2-to-V3 upgrade suite: 106/106 before the added observed lock-wait test. Zero failures/errors/skips. Restricted runtime replay: 48/48 service tests, five privilege denials and independent balance comparison. See docs/TEST_REPORT.md.

## Phase 2A gate
- [x] V3 migration on existing V2 database with simulated history, no migration rewrites.
- [x] Exact transfer template, secure projection path, one Spring transaction and deterministic insufficient-funds rejection.
- [x] Real PostgreSQL coverage for transfer receipt, invalid direct SQL, partial and outer rollback, competing spends, opposite directions and mixed funding/transfers.
- [x] Fresh migration and restricted runtime replay.
- [ ] Owner Windows and CI verification; then checkpoint commit/tag.

## Decisions and limitations
Insufficient funds is an SQL exception from the seal, which aborts the transaction; it must not be caught and committed as a successful operation. Phase 2B will require a safe transaction/savepoint boundary to persist deterministic rejections. Repeated requests are distinct operations today. UUID ordering is per operation; caller-composed transactions and unrelated database locks can still deadlock, and automatic retries are intentionally not provided. The actor UUID is internal metadata, not authorization. The sandbox lacks Java release metadata; normal release compilation is pending owner/CI. Use only the dedicated ledgercore_test DB; simulated immutable history is retained between runs. No real money.

## Next proposed task (not started)
Phase 2B — durable scoped idempotency, canonical request fingerprint, replay and conflict behavior, atomic success/rejection recording. Keep HTTP mutations closed. Proceed only after owner verification and approval.
