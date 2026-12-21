# Changelog

## 0.1.0 — Local portfolio release (2026-12-21)
- Optional loopback-only Docker Compose deployment with dedicated PostgreSQL volume, non-root API image, separate one-shot Flyway migration/grants process and restricted runtime identity.
- Deployment smoke for role boundaries, exact transfer/reversal balances, local receipt delivery and persisted replay through service restarts; added hosted deployment job and frontend model tests to CI.
- Release guide, version and handoff updates; no financial API, migrations, accounting rules or dependencies changed. Windows 217/217 regression and hosted CI #25/#26 green at a99334b. Native restart/replay also verified; release publication follows final documentation CI.

## 0.1.0-SNAPSHOT — Phase 6
- Opt-in real PostgreSQL service benchmark with disjoint, contended and identical-key workloads, bounded workers, nearest-rank latency, unique commit throughput and invariant checks.
- Reproducible JSON report, metrics unit tests and local security verification record.
- Production code, migrations, dependencies and CI unchanged.

## 0.1.0-SNAPSHOT — Phase 5
- Same-origin local developer dashboard with authenticated USER and ADMIN workflows, exact paise formatting and frozen keyed replay.
- Session identity read endpoint, exact public static asset allowlist and restrictive content security policy.
- No new dependencies, migrations or ledger write-path changes.
- Dashboard unit and HTTP authorization checks; no public deployment.

## 0.1.0-SNAPSHOT — Phase 4B
- V7 atomic event enqueue at journal seal and backfill for previous posted journals.
- Local deduplicated receipts, bounded lease worker, fencing, backoff and explicit dead state; worker opt-in.
- Admin queue snapshot, bounded recent event list and actual process counters/timer.
- Preserve V1–V6, financial service writers and API security model; no external broker or deployment.

## 0.1.0-SNAPSHOT — Phase 4A
- V6 database-backed bearer identities, disjoint USER/ADMIN and fail-closed HTTP allowlist.
- Owner-scoped account, transaction and journal reads; keyed transfer, admin funding and reversal, admin-only reconciliation.
- Exact integer JSON validation, safe error codes, credential lifecycle/operator guide and real PostgreSQL HTTP tests.
- Preserve V1–V5, existing ledger writers, Maven and CI. No public deployment or outbox yet.

## 0.1.0-SNAPSHOT — Phase 3B
- Add independent on-demand read-only reconciliation with consistent snapshot and structured discrepancy evidence.
- Add rollback-only fault injection, snapshot isolation, 100-request contention and replay checks, and real lock timeout rollback verification.
- Keep migrations V1–V5 and application write path unchanged. No public mutations, automatic repair, scheduler or benchmark claims.

## 0.1.0-SNAPSHOT — Phase 3A
- Add V5 unique original-transfer link and full compensating REVERSAL template; preserve original history and V1–V4 migrations.
- Extend keyed service with reversal-specific fingerprint, immutable receipt link and durable duplicate rejection.
- Verify exact compensation, insufficient funds, concurrent reversals and spends, rollback and direct SQL invalid links.
- Keep public financial routes closed; no partial reversals or reconciliation job yet.

## 0.1.0-SNAPSHOT — Phase 2B
- Add V4 immutable terminal idempotency claims, versioned SHA-256 request fingerprint and constrained success link.
- Add keyed funding and transfer service; unique claim, replay, conflict detection and savepoint-based deterministic rejection handling.
- PostgreSQL remains the only projection writer. Legacy internal unkeyed methods preserved for tests and setup.
- No public mutations, retry policy, authorization or key expiry.

## 0.1.0-SNAPSHOT — Phase 2A
- Add V3 atomic user-to-user TRANSFER template and locked balance checks; preserve V1/V2 and existing grants.
- Share one JDBC journal writer between funding and transfer services; map only insufficient-funds SQLSTATE to a domain error.
- Verify direct SQL rejection, exact receipts, rollback, real lock waiting, competing spends and mixed funding/transfers.
- Keep HTTP financial routes closed; no idempotency or retries yet.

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
