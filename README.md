# LedgerCore

A simulated financial transaction-processing engine, built as a modular Java/Spring Boot application with PostgreSQL. The goal is to demonstrate measurable database correctness: balanced journals, atomic transfers, concurrency-safe balances, durable idempotency, compensating reversals and reconciliation.

**Status:** Phase 0 foundation. No account or transaction operations exist yet. No real funds, banking integrations, payment gateways or investments are supported. See [PROJECT_STATE.md](PROJECT_STATE.md) for actual verification, and [ROADMAP.md](ROADMAP.md) for gated scope.

## Technology
- Java 21 LTS, Spring Boot 3.5.16, Maven Wrapper (Maven 3.9.11).
- PostgreSQL 17 target, Spring JDBC, Flyway, HikariCP (four connections by default).
- JUnit 5, Spring Boot integration tests, GitHub Actions. No H2, Redis, Kafka or Docker requirement for local development.
- React + TypeScript dashboard deferred until the backend is verified.

## Run locally (Windows)
Install a **full JDK 21** and PostgreSQL 17. Check `java -version` and `javac -version`. In PostgreSQL, create a dedicated local role and database (replace the illustrative password):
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
On Linux/macOS, use `export LEDGER_DB_PASSWORD=...` and `./mvnw` instead. The first run needs Maven Central access. The application binds to localhost on 8080 by default. Check `http://127.0.0.1:8080/actuator/health`. The application has no business routes and denies all other requests; no authentication flows exist yet. Flyway applies and validates the reference-data migration. Startup should fail if the DB is unavailable or credentials are misconfigured.

Never commit your password; `.env.example` is illustrative and **not loaded automatically**. Use shell environment variables. Configure `LEDGER_PORT` for a port conflict. For low memory, set `MAVEN_OPTS=-Xmx512m` in the shell and keep the local DB pool small. Avoid running other projects simultaneously.

## Verification
```powershell
.\mvnw.cmd clean test
# Point the same three database environment variables at a SEPARATE empty test DB.
.\mvnw.cmd -Ppostgres-it clean verify
```
The PostgreSQL profile requires real PostgreSQL and applies migrations to that database. Never point it at production or shared data. The CI workflow supplies an isolated PostgreSQL service. Unit tests alone do not validate database locking, transaction atomicity or concurrency, which are not implemented.

## Engineering documentation
- [Architecture](ARCHITECTURE.md)
- [Accounting model](docs/ACCOUNTING_MODEL.md)
- [Transaction guarantees and risks](docs/TRANSACTION_GUARANTEES.md)
- [API](docs/API.md)
- [Test report](docs/TEST_REPORT.md)
- [Benchmark plan](docs/BENCHMARKS.md)
- [Roadmap](ROADMAP.md)

If C: has limited space, install the JDK/PostgreSQL on a drive with sufficient free storage. Maven downloads dependencies on the first build; optionally use `-Dmaven.repo.local=F:\MavenRepository` (adjust path) and set `MAVEN_USER_HOME` to a directory on that drive for the wrapper distribution. A full JDK 21 is required for the normal build.
