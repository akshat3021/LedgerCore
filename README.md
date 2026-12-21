# LedgerCore

A simulated financial transaction-processing engine, built as a modular Java/Spring Boot application with PostgreSQL. The goal is to demonstrate measurable database correctness: balanced journals, atomic transfers, concurrency-safe balances, durable idempotency, compensating reversals and reconciliation.

**Status:** Phase 6 verification and measured service-call benchmark; Phase 5 local developer dashboard over the authenticated API; Phase 4B transactional event outbox, database-local delivery/recovery, measured admin telemetry and authenticated local API for account creation, funding, atomic transfers, compensating reversals and read-only reconciliation with durable keyed replay. Spring JDBC orchestrates sealed, balanced simulated journals in one Spring-managed transaction; PostgreSQL remains the only balance projection writer. Explicit USER/ADMIN routes and owner-scoped reads; no public deployment approved. No real funds, banking integrations, payment gateways or investments are supported. See [PROJECT_STATE.md](PROJECT_STATE.md) for actual verification, and [ROADMAP.md](ROADMAP.md) for gated scope.

## Technology
- Java 21 release target (build JDK 21–25), Spring Boot 3.5.16, Maven Wrapper (Maven 3.9.11).
- PostgreSQL 17 target, Spring JDBC, Flyway, HikariCP (four connections by default).
- JUnit 5, Spring Boot integration tests, GitHub Actions. No H2, Redis, Kafka or Docker requirement for local development.
- Dependency-free same-origin HTML/CSS/JavaScript dashboard; no second build pipeline.

## Run locally (Windows)
Install a **full JDK 21–25** and PostgreSQL 17 (Java 21 is the CI target). Check `java -version` and `javac -version`. In PostgreSQL, create a dedicated local role and database (replace the illustrative password):
```sql
CREATE ROLE ledgercore LOGIN PASSWORD 'replace-with-your-local-password';
CREATE DATABASE ledgercore OWNER ledgercore;
```
In PowerShell, from this directory:
```powershell
$env:LEDGER_DB_URL = "jdbc:postgresql://localhost:5432/ledgercore"
$env:LEDGER_DB_USER = "ledgercore"
$env:LEDGER_DB_PASSWORD = "your-local-password"
.\mvnw.cmd clean test
.\mvnw.cmd spring-boot:run
```
On Linux/macOS, use `export LEDGER_DB_PASSWORD=...` and `./mvnw` instead. The first run needs Maven Central access. The application binds to localhost on 8080 by default. Check `http://127.0.0.1:8080/actuator/health`. Provision separate local USER and ADMIN bearer credentials using [the authentication guide](docs/AUTHENTICATION.md). All other non-allowlisted routes are denied. Flyway applies and validates V1 (reference data), V2 (sealed funding ledger), V3 (atomic user transfers), V4 (durable idempotency), V5 (compensating reversals), V6 (API identities), and V7 (transactional outbox). Startup should fail if the DB is unavailable or credentials are misconfigured. Set LEDGER_OUTBOX_ENABLED=true to enable the local receipt worker; enqueue is always active. See [outbox and operational telemetry](docs/OUTBOX.md).

Never commit your password; `.env.example` is illustrative and **not loaded automatically**. Use shell environment variables. Configure `LEDGER_PORT` for a port conflict. For low memory, set `MAVEN_OPTS=-Xmx512m` in the shell and keep the local DB pool small. Avoid running other projects simultaneously.

Open the [local dashboard](http://127.0.0.1:8080/dashboard/index.html) using the [demonstration guide](docs/DASHBOARD.md).

## Performance benchmark

Run the opt-in [PostgreSQL benchmark](docs/BENCHMARK.md) on a dedicated test database; report completed calls/s, unique commits/s, and P50/P95/P99 per scenario, each with correctness assertions. See [security review](docs/SECURITY_REVIEW.md). These are local service-call results, not production TPS claims.

## Verification
```powershell
.\mvnw.cmd clean test
# Configure the separate disposable ledgercore_test DB and its credentials.
.\mvnw.cmd -Ppostgres-it clean verify
```
The PostgreSQL profile requires an explicitly configured real PostgreSQL database named exactly `ledgercore_test` and checks the resolved connection URL before Spring starts migrations. Integration tests commit bounded simulated data and intentionally retain immutable history, so use only a dedicated disposable test database. Repeated test runs append small test records with fresh UUIDs. Never point it at production or shared data. Reconciliation fault tests temporarily disable selected guards inside rollback-only transactions as the migration owner; no corrupt data or altered triggers commit. The CI workflow supplies an isolated PostgreSQL service. Unit tests alone do not validate database locking, transaction atomicity or concurrency. The real PostgreSQL suite checks schema integrity, overlapping funding of different and identical recipient accounts, internal service validation, persisted receipts and rollback after SQL and deferred-commit failures. Transfer checks include direct SQL rejection, competing spends, opposite-direction transfers and funding/transfer overlap. Keyed funding and transfers record immutable successes or business rejections with the ledger; matching retries replay, conflicting payloads fail. Tests cover concurrent duplicate claims, rollback, and replay across JVMs. Reversals compensate a sealed transfer in full without editing its history; the unique original link and locked recipient balance prevent duplicate compensation and overspend. Reconciliation independently derives posted balances and detects projection drift, journal/template/link errors, reserve/claims differences and invalid idempotency outcomes in a repeatable-read snapshot. Correctness workloads submit 100 requests using four workers and the four-connection pool; these are not throughput benchmarks.

The HTTP integration suite exercises real authenticated requests, disabled/rotated credentials, ownership and role isolation, exact JSON minor units, replay and reconciliation.

## Engineering documentation
- [Architecture](ARCHITECTURE.md)
- [Accounting model](docs/ACCOUNTING_MODEL.md)
- [Transaction guarantees and risks](docs/TRANSACTION_GUARANTEES.md)
- [Database role boundaries](docs/DATABASE_ROLES.md)
- [API](docs/API.md)
- [Outbox and observability](docs/OUTBOX.md)
- [Local authentication and provisioning](docs/AUTHENTICATION.md)
- [Continuation handoff](PROJECT_HANDOFF.md)
- [Test report](docs/TEST_REPORT.md)
- [Benchmark plan](docs/BENCHMARKS.md)
- [Roadmap](ROADMAP.md)

If C: has limited space, install the JDK/PostgreSQL on a drive with sufficient free storage. Maven downloads dependencies on the first build; optionally use `-Dmaven.repo.local=F:\MavenRepository` (adjust path) and set `MAVEN_USER_HOME` to a directory on that drive for the wrapper distribution. A full JDK 21–25 is required for the normal build; the compiler targets Java 21.
