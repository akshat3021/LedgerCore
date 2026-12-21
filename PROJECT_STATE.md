# LedgerCore — project state

Owner: Akshat Aswal | Checkpoint date: 2026-12-20 | Version: 0.1.0-SNAPSHOT

## Current phase
**PHASE_3A_AWAITING_OWNER_VERIFICATION.** Phase 2B accepted: owner Windows full verify showed 97 PostgreSQL integration cases, zero failures/errors/skips and BUILD SUCCESS; GitHub Actions #11 (main) and #12 (phase-2b) passed at `bce8ea428a153414bcdfba15b377ec00c32b4415`. Phase 3A implemented on that exact baseline; no commit or push performed.

## Implemented
- Java 21 release target (build JDK 21–25), Spring Boot 3.5.16, Maven 3.9.11, PostgreSQL 17. V1–V4, Maven and CI unchanged.
- Account creation, sealed simulated FUND and TRANSFER with database-managed balance projections, UUID-ordered locks, immutable posted history and deferred commit validation.
- V4 durable idempotency: actor/operation/key scope, canonical SHA-256 fingerprint, immutable terminal success/rejection, sealed transaction link and deferred pending-claim guard. Keyed funding and transfer with nested JDBC savepoint; unexpected errors roll back the entire claim.
- V5 REVERSAL: full compensation of one sealed TRANSFER only, exact opposite accounts/amount/currency, unique original UUID link, unchanged original journal/postings. The original recipient must have sufficient current balance. Both account projections change atomically, reserve and aggregate claims unchanged. No unkeyed reversal.
- Keyed reversal appends original UUID to the canonical fingerprint, preserves earlier hashes, returns immutable original linkage on success and durable ALREADY_REVERSED after a conflicting original-link insert. Failed attempts leave no reversal; only recognized domain rejections survive the nested rollback.
- No public financial HTTP routes or real money.

## Phase 3A gate
- [x] V5 upgrade on populated V4 database and old receipt replay.
- [x] Exact reversal and original immutability, same-key replay, distinct-key rejection, invalid original and payload conflict.
- [x] Concurrent same/different keys, competing spend, insufficient funds and rollback; direct invalid template/link tests.
- [x] Final fresh suite: 159/159 (40 unit, 119 PostgreSQL integration); restricted runtime: 88/88 repeated service tests and nine privilege denials. See test report.
- [ ] Owner Windows and CI verification; then checkpoint commit/tag.

## Decisions and limitations
Full-value transfer reversals only; no funding reversals, reversal of a reversal, partial reversal, new withdrawal or automated refund. Actor IDs are trusted metadata, not authorization. Keys remain case-sensitive 1–128 ASCII letters, digits or ._:- without expiry. Legacy unkeyed funding/transfer remain for setup/regression and do not deduplicate. No automatic retry, reconciliation job, public mutation endpoints or production security claim. Calls inside outer transactions are provisional until commit; callers can introduce lock cycles/isolation changes. A privileged schema owner can override database guards. The sandbox compiler requires source/target 21 fallback because it lacks ct.sym; normal release compilation remains owner/CI work. Use only a dedicated disposable ledgercore_test database.

## Next proposed task (not started)
Phase 3B — independent reconciliation, discrepancy evidence, concurrent reliability scenarios including 100 requests; no silent repair. Proceed after owner verification and approval.
