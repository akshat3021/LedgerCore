# LedgerCore — project state

Owner: Akshat Aswal | Checkpoint date: 2026-12-18 | Version: 0.1.0-SNAPSHOT

## Current phase
Phase 0 implemented and verified in the available sandbox with a documented Java compiler workaround. **Paused at Phase 0 gate:** owner approval and standard full-JDK/Windows build or CI verification remain before proceeding. The core transaction engine does not exist yet.

## Verified implementation
- Independent Maven project, Java 21, Spring Boot 3.5.16, Maven Wrapper 3.9.11, explicit JDBC, native PostgreSQL 17 compatibility and Flyway V1.
- MonetaryPolicy validates exact INR, positive bounded minor-unit operation amount and nonnegative bounded normal balance.
- Reference currency V1 (INR, two minor-unit decimals) applied to real PostgreSQL 17.6 and database constraints tested.
- Health-only localhost application, no financial or admin endpoints; security denies other routes; no generated login.
- JAR compiled, packaged and smoke tested; database restart preserved V1 and Flyway did not rerun it.
- 16 unit cases and 4 PostgreSQL integration cases passed (20/20), zero failures/errors/skipped, with local source/target compiler override. See docs/TEST_REPORT.md.
- CI workflow configured, not yet executed on GitHub; no GitHub remote, push, deployment or license choice made.

## Decisions
Modular monolith; one database; Spring JDBC instead of JPA for explicit transactions and locking. INR integer paise, debit-normal simulated reserve asset and credit-normal user liability. Max operation 10^12 minor units; max account balance 10^15. These are initial simulation policies requiring owner review, not real financial limits. Four database connections by default. Enforce financial controls at app, DB and transaction layers. No external services or dashboard yet.

## Phase 0 acceptance criteria
- [x] Evaluate and pin Java/Maven/Spring Boot; choose PostgreSQL/JDBC/Flyway.
- [x] Minimum public release and phase gates defined.
- [x] Invariants, double-entry sign conventions, proposed schema, lifecycle and risk register documented.
- [x] Maven structure and Windows/Linux wrappers, environment sample, build/CI configuration.
- [x] Run real PostgreSQL migration, unit and integration suite and packaged JAR smoke test (sandbox source/target override).
- [x] Report exact results, limitations and next proposed work.
- [ ] Standard unmodified Maven compiler release build on a full JDK 21 (owner Windows/CI check).

## Known limitations
Current database holds reference currency data only. V1 CHECKs restrict currency/scale but an owner may still delete the row. Protect reference data with role privileges later. No complete account, ledger, authorization, idempotency or transaction functionality. No measured benchmarks. Sandbox JRE lacks ct.sym; Windows/full JDK build and hosted CI not run. Temporary test DB used an isolated privileged role and no actual user data. No publicly accessible endpoints should be added before proper auth and ownership design.

## Next proposed task (awaiting owner approval)
Phase 1A — detailed database accounting schema and sealed journal write protocol. Add account/reserve and balance projections, transaction/journal/posting tables, same-currency FKs, CHECKs, deferred cross-row balance and existence validation, immutability/sealing safeguards; design least-privilege migration/runtime role boundaries. Prove valid and invalid COMMIT outcomes on PostgreSQL, include deterministic funding template, rollback checks, and independent ledger-derived balance comparison. Keep endpoints unavailable while security is not ready. Only proceed to Phase 1B/funding services after schema acceptance.

Owner study: derive debit/credit postings for fund, transfer and withdrawal; explain why projected and ledger-derived balances must be independently comparable. Explain CHECK constraints vs deferred trigger and ACID commit.
