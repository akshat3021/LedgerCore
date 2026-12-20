# LedgerCore — project state

Owner: Akshat Aswal | Checkpoint date: 2026-12-20 | Version: 0.1.0-SNAPSHOT

## Current phase
**PHASE_2B_AWAITING_OWNER_VERIFICATION.** Phase 2A accepted: owner's Windows full verify screenshot showed 79 PostgreSQL integration cases, zero failures/errors/skips and BUILD SUCCESS; GitHub Actions #9 (main) and #10 (phase-2a) passed at `f97e3cf67c228fb84db279d3441014d368733b34`. Phase 2B implemented against that cloned baseline; no Phase 2B commit or push performed.

## Implemented
- Java 21 release target (build JDK 21–25), Spring Boot 3.5.16, Maven 3.9.11, PostgreSQL 17. V1–V3, Maven and CI configuration unchanged.
- Account creation, sealed simulated FUND and TRANSFER with database-managed balance projections, UUID-ordered locks, immutable posted history and deferred commit validation.
- V4 adds actor/operation/key primary key, canonical SHA-256 request hash, immutable terminal success/rejection and a unique linked transaction verified against the sealed journal and fingerprint. PENDING may exist only inside a transaction; the deferred guard prevents unfinished commits.
- IdempotentLedgerService exposes keyed internal funding and transfer, shared validation and JDBC writer, matching replay and conflicting fingerprint rejection. First response and replay are reconstructed from immutable database facts.
- JDBC savepoint retains a winning claim while rolling back only failed ledger writes for explicit P2001 (insufficient funds) or P2002 (balance limit). Unexpected or deferred commit failures roll back the whole operation. Legacy unkeyed internal calls remain for setup/regression; they are not replay-safe.
- No public business HTTP routes or real money.
- Sandbox fresh final suite: **136/136** (39 unit, 97 real PostgreSQL integration); earlier V3-to-V4 upgraded DB run: 134/134 before two additional cases. Zero failures/errors/skips. Restricted runtime repeat: 66/66 service tests, eight privilege denials and cross-JVM replay without another credit. See docs/TEST_REPORT.md.

## Phase 2B gate
- [x] V4 applies without changing V1–V3.
- [x] Versioned request fingerprint, scoped claim, durable immutable outcome and exact replay.
- [x] SQL locking and savepoint semantics; pre-claim validation, stable rejection and unexpected failure rollback.
- [x] Concurrent identical and conflicting requests, observed wait and rollback takeover, prior receipt replay, independent ledger invariant checks.
- [x] Fresh migration, restricted runtime replay and cross-JVM receipt verification.
- [ ] Owner Windows and CI verification; then checkpoint commit/tag.

## Decisions and limitations
Keys are 1–128 case-sensitive ASCII letters, digits or ._:- with no expiry. Actor IDs are trusted internal metadata, not authentication. Future HTTP callers must authenticate and authorize every operation including replay. No automatic retry, public HTTP mutation, real money, reversal, reconciliation job or production security claim. Normal keyed calls use READ COMMITTED; a caller transaction can change isolation and returned facts are provisional until commit. No promise of exactly-once network delivery; a matching key resolves an ambiguous response. A privileged schema owner can override guards. Standard release compilation pending Windows/CI (sandbox Java runtime lacks ct.sym). Tests require disposable ledgercore_test: committed simulated history is retained, including a fixed restart evidence scope; the cap saturation test is rollback-only.

## Next proposed task (not started)
Phase 3A — compensating reversal of an eligible transfer with exact opposite postings, original journal preserved, unique reversal link, locked sufficient recipient balance and tests. Phase 3B — independent reconciliation, discrepancy handling and reliability gates. Proceed only after owner verification and approval.
