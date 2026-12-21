# LedgerCore v0.1.0

First local portfolio release of LedgerCore, a simulated financial ledger and transaction-processing engine built with Java 21, Spring Boot, Spring JDBC and PostgreSQL 17.

## Highlights

- PostgreSQL-enforced balanced double-entry journals, sealed history, atomic account funding and transfers, and concurrency-safe balance projections.
- Durable scoped idempotency with exact result replay, deterministic rejections and compensating reversals.
- Independent read-only reconciliation, transactional outbox with local receipt deduplication, lease fencing and bounded retries.
- Authenticated USER/ADMIN HTTP API and same-origin operations dashboard for account history, transfers, journals, funding, reversal, event monitoring and reconciliation.
- Optional local Docker Compose deployment with a persistent demo database, one-shot Flyway migration, non-root application and separate restricted runtime role.
- Reproducible service-layer performance benchmark, regression tests, deployment smoke and detailed engineering documentation.

## Verification

The Phase 7 implementation checkpoint (`a99334b`, phase-7) passed the owner Windows Java build: 43 unit tests and 174 real PostgreSQL integration tests, zero failures/errors/skips. Hosted workflows #25/#26 were green; the native restricted-role smoke also verified persisted replay and balances across application/database restart. The frontend model has four tests.

The owner Phase 6 benchmark recorded 2,048 timed service calls across eight batches: 1,282 distinct commits and outbox events, 510 successful replays, 256 expected insufficient-funds rejections and zero independent reconciliation discrepancies. These are local workload measurements, not authenticated HTTP throughput or production TPS.

## Getting started

Use the repository README for native Java/PostgreSQL setup or docs/DEPLOYMENT.md for the optional local Compose workflow. Provision private USER/ADMIN bearer tokens as documented; no default application credentials are supplied. Use a separate disposable database for regression tests and benchmarks.

## Scope

All balances are simulated INR minor units. No real money, online banking integrations, public registration, public deployment, external message broker, production capacity guarantee, vulnerability audit or disaster recovery certification is included. This release is meant for local engineering evaluation and portfolio demonstrations.
