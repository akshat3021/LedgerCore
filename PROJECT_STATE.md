# LedgerCore — project state

Owner: Akshat Aswal | Checkpoint date: 2026-12-20 | Version: 0.1.0-SNAPSHOT

## Current phase
**PHASE_1A_AWAITING_OWNER_VERIFICATION.** Phase 0 was approved: owner Windows build (JDK 25.0.1 targeting Java 21, PostgreSQL 17.12) 20/20 tests and GitHub Actions run #3 passed at main commit `3373dec1f49043b7324db418c5e08aa84f0ced7b`. Phase 1A was started with owner approval from that actual cloned GitHub baseline. No Phase 1A commit or push performed.

## Implemented and verified
- Java 21 release target with build JDK 21–25, Spring Boot 3.5.16, Maven 3.9.11, PostgreSQL 17 and JDBC/Flyway. V1 unchanged.
- V2 creates account, account_balance, financial_transaction, journal, posting and ledger_derived_balance; seeds exactly one system reserve. Account creation initializes a zero projection.
- Only FUND is enabled. In one SQL transaction, create transaction/draft, post reserve debit + user credit, seal exactly once. Seal validates exact accounts/directions/amounts/count; deferred checks reject COMMIT without a posted journal. Both projections are incremented atomically, under database UUID-ordered account locks.
- Journal, postings, transaction and account identity cannot be changed/deleted by ordinary DML. No direct projection edits or TRUNCATE. Separate migration/runtime role grant design and reproducible smoke verified with non-superusers.
- Independent numeric balance derivation agrees with stored projections, including after simultaneous funding of different and identical recipients and explicit rollback after seal.
- Test guard requires explicit dedicated `ledgercore_test` URL before context initialization, rejects separate Flyway/Hikari URL overrides. No business HTTP routes.
- Final sandbox suite: 28 unit and 31 real PostgreSQL integration cases = **59/59**, zero failures/errors/skips. Earlier 55-case suite also passed on V1 upgrade, fresh installation and repeat using PostgreSQL 17.6. Runtime privilege smoke separately passed (one funding operation, five denials and independent balance comparison). See docs/TEST_REPORT.md for commands and exact scope.

## Phase 1A gate
- [x] Accounting schema and versioned migration with V1 preserved.
- [x] Deterministic funding template, one reserve, zero initial projections, same-currency keys and bounded amounts.
- [x] Deferred commit validation, sealed journal/posted history guards, transaction rollback and derived balance comparison.
- [x] Real PostgreSQL test evidence including two overlapping-funding cases, migration upgrade, fresh install and repeat.
- [x] Document migration/runtime separation and verify optional runtime grants in isolated database.
- [x] Keep API closed; do not expose real-money functionality.
- [ ] Owner Windows verification and GitHub Actions for Phase 1A.

## Design decisions and limitations
V2 intentionally allows only FUND and ACTIVE account creation; transfer, withdrawal, reversal, status change, ownership authorization and idempotency must be implemented in later approved phases. Projection writes moved into trusted database triggers rather than duplicating application-side updates. No full ledger service/reconciliation job, outbox, performance benchmark or public demo. The depth guard is defense against accidental DML, not a security boundary; a database owner/superuser can change DDL or disable triggers. Optional distinct runtime grants were tested with non-superusers in the temporary sandbox, not deployed to the owner's database. Standard Java 21 release compilation of Phase 1A remains for owner/CI; sandbox compiler lacks release metadata and used explicit Java 21 source/target. The test DB retains small simulated immutable funding history between runs; always use the dedicated ledgercore_test DB. No real funds.

## Next proposed task (not started)
Phase 1B — internal Spring JDBC account and funding services, validation, repository orchestration and Java transaction boundaries, using V2's single trusted seal/projection path. Add service-level PostgreSQL tests, including rollback; keep financial HTTP routes closed until authentication and ownership verified. Proceed only after owner reviews and verifies Phase 1A.
