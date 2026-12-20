# LedgerCore — project state

Owner: Akshat Aswal | Checkpoint date: 2026-12-20 | Version: 0.1.0-SNAPSHOT

## Current phase
**PHASE_1B_AWAITING_OWNER_VERIFICATION.** Phase 1A was accepted: owner Windows `mvnw.cmd -Ppostgres-it clean verify` screenshot showed 31 integration cases, no failures/errors/skips and BUILD SUCCESS. GitHub Actions runs #5 (main) and #6 (phase-1a) passed at `ac87d2042f587d167b9b2b72f0a8b62734191a5f`. Phase 1B is implemented against that cloned baseline; no Phase 1B commit or push performed.

## Implemented and verified
- Java 21 release target (build JDK 21–25), Spring Boot 3.5.16, Maven 3.9.11, PostgreSQL 17 and JDBC/Flyway. V1/V2 and toolchain unchanged.
- V2 seals exact two-posting FUND journals, rejects incomplete commits, protects posted history and updates both projections atomically using database UUID-ordered account locks. User accounts start with zero balance; reserve is unique per currency.
- Internal AccountService creates and reads user accounts and looks up the reserve; FundingService validates input and orchestrates transaction, draft, postings and seal in one Spring JDBC transaction. Returned receipts identify persisted financial transactions and journals.
- No direct Java balance writes; no business HTTP routes. Actor and owner UUIDs are trusted internal metadata, not authentication.
- Tests cover persisted receipts, validation, rollback after partial writes and after seal, deferred commit failures, concurrent same-account funding, and independent balance derivation.
- Full sandbox suite: **83/83** (28 unit + 55 real PostgreSQL integration), zero failures/errors/skips, on both previously migrated and fresh databases with non-superuser schema owner. Separate restricted-runtime replay passed all 24 service tests; role smoke passed one funding operation, five privilege denials and independent balance comparison. See docs/TEST_REPORT.md.

## Phase 1B gate
- [x] Account creation and read paths using explicit JDBC and database-created zero balances.
- [x] Validated internal FUND service and durable receipts for standalone successful transactions.
- [x] Preserve V1/V2 single authoritative seal/projection path; no public mutations.
- [x] Real PostgreSQL tests including failure atomicity and concurrent funding.
- [x] Repeat on fresh database and validate new service methods using restricted runtime grants.
- [ ] Owner Windows full verification and hosted CI; then checkpoint commit/tag.

## Design decisions and limitations
Spring's default REQUIRED transaction propagation allows composable operations; a receipt inside an outer transaction is provisional until its commit. No idempotency or automatic retries yet: repeated identical valid requests create separate FUND operations. Account ownership authorization, transfers, withdrawals, reversals and status changes remain future phase work. Database owner/superuser can bypass DDL controls. Runtime-role verification is isolated sandbox evidence, not a deployed permission or public security claim. The sandbox runtime lacks ct.sym, so Java 21 source/target was used instead of the normal release compiler flag; the normal Phase 1B build is pending owner/CI. Use only the disposable ledgercore_test database; tests retain small simulated history. No real funds.

## Next proposed task (not started)
Phase 2A — atomic user-to-user transfers using a new V3 migration, exact balanced posting rules, locked balance checks and rollback tests. Phase 2B — durable idempotency and replay/conflict tests. Keep HTTP mutations closed. Proceed only after owner verification and approval.
