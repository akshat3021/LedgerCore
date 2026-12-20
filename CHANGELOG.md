# Changelog

## 0.1.0-SNAPSHOT — Phase 1B
- Add internal account creation/inspection and reserve lookup through Spring JDBC.
- Add simulated FUND service with one Spring transaction, sealed V2 posting path and immutable receipt.
- Verify service validation, concurrent funding, rollback and deferred commit failure on PostgreSQL.
- Preserve V1/V2, deny all financial HTTP routes; no transfer or idempotency yet.

## 0.1.0-SNAPSHOT — Phase 1A
- Add V2 sealed double-entry funding schema, deterministic system reserve, bounded database-managed projections and independent balance view.
- Reject malformed funding, unsealed commits, history mutations, late postings and direct projection writes; preserve V1.
- Add dedicated-test-database guard, PostgreSQL integration coverage and optional separated-runtime grants.
- No financial HTTP routes, Java funding service, transfers or idempotency yet.

## 0.1.0-SNAPSHOT — Phase 0
- Establish Java 21/Spring Boot modular monolith, explicit JDBC and PostgreSQL/Flyway foundation.
- Document accounting conventions, proposed schema, risk controls, and phased acceptance gates.
- Implement single-currency reference migration, bounded integer amount policy, and health-only fail-closed HTTP shell.
- Provide unit and real PostgreSQL integration checks with CI configuration.
- No financial accounts, journal posting, transfer, authentication or dashboard implementation yet.
