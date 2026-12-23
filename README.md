# LedgerCore

[![LedgerCore CI](https://github.com/akshat3021/LedgerCore/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/akshat3021/LedgerCore/actions/workflows/ci.yml)

A simulated financial transaction-processing engine, built as a modular Java/Spring Boot application with PostgreSQL. The goal is to demonstrate measurable database correctness: balanced journals, atomic transfers, concurrency-safe balances, durable idempotency, compensating reversals and reconciliation.

**Version:** [v0.1.0](https://github.com/akshat3021/LedgerCore/releases/tag/v0.1.0) — completed local portfolio simulator. No real money or public deployment. [Architecture](ARCHITECTURE.md) · [Release guide](docs/RELEASE.md).

## Engineering highlights

- PostgreSQL-enforced balanced double-entry journals and atomic, concurrency-safe transfers.
- Durable idempotency with exact request replay, immutable compensating reversals and independent reconciliation.
- Transactional outbox with leased retries, deduplicated local receipts and operational telemetry.
- Authenticated USER/ADMIN API and browser console, with account ownership enforced server-side.
- Reproducible PostgreSQL integration tests, measured service-call benchmarks and optional local Compose deployment.

## Dashboard walkthrough

I captured these screenshots during a local PostgreSQL demonstration. Browser chrome and the taskbar were cropped; app content was not altered. All amounts are simulated INR.

**Accounts — funding, transfer and reversal**

A ₹1,000 funding followed by a ₹250 transfer and full reversal restored the original account to ₹1,000 and the recipient to ₹0.

![USER account balances after full reversal](docs/screenshots/accounts.png)

<details>
<summary>Journal, reconciliation and event delivery evidence</summary>

**Journal inspector** — the original transfer posted equal debits and credits of ₹250.

![Balanced ₹250 transfer journal](docs/screenshots/journal.png)

**Independent reconciliation** — three accounts (including the system reserve), three transactions, zero reported discrepancies.

![ADMIN reconciliation result with zero discrepancies](docs/screenshots/reconciliation.png)

**Event monitor** — all three financial events delivered to the local receipt consumer; each took one attempt.

![ADMIN event monitor showing FUND, TRANSFER and REVERSAL delivered](docs/screenshots/events.png)

</details>

To reproduce the walkthrough, follow [local setup](#run-locally) and the [dashboard demonstration guide](docs/DASHBOARD.md). The dashboard runs locally; no public instance is hosted.

## Architecture at a glance

```mermaid
flowchart TD
    U["USER / ADMIN browser or API client"] --> A["Spring Security + REST API"]
    subgraph APP["Java / Spring Boot"]
        A --> W["Keyed ledger service"]
        A --> R["Independent reconciliation"]
        A --> Q["Event monitor"]
        P["Optional outbox worker"]
    end
    subgraph DB["PostgreSQL"]
        L["Accounts, projections, journals and idempotency"]
        O["Transactional outbox"]
        C["Durable local receipts"]
        L -->|"Journal seal: enqueue in same transaction"| O
    end
    W -->|"Atomic JDBC write"| L
    R -->|"Read-only snapshot"| L
    Q -->|"Read queue state"| O
    P -->|"Claim and acknowledge"| O
    P -->|"Separate receipt transaction"| C
```

The database enforces balanced, immutable postings and updates account projections at journal seal. Reconciliation derives balances independently. The outbox worker records a local durable receipt; no external broker or network delivery guarantee is implied. See [architecture](ARCHITECTURE.md) and [transaction guarantees](docs/TRANSACTION_GUARANTEES.md).

## Technology
- Java 21 release target (build JDK 21–25), Spring Boot 3.5.16, Maven Wrapper (Maven 3.9.11).
- PostgreSQL 17 target, Spring JDBC, Flyway, HikariCP (four connections by default).
- JUnit 5, Spring Boot integration tests, GitHub Actions. No H2, Redis, Kafka or Docker requirement for local development.
- Dependency-free same-origin HTML/CSS/JavaScript dashboard; no second build pipeline.

## Run packaged local demo (optional Docker)

Use the [deployment guide](docs/DEPLOYMENT.md) for a loopback-only Compose deployment with persistent PostgreSQL, one-shot migrations, distinct runtime credentials and restart smoke. Docker is optional.

## Run locally
Install a **full JDK 21–25** and PostgreSQL 17 (Java 21 is the CI target). Check `java -version` and `javac -version`. In PostgreSQL, create a dedicated local role and database (replace the illustrative password):
```sql
CREATE ROLE ledgercore LOGIN PASSWORD 'replace-with-your-local-password';
CREATE DATABASE ledgercore OWNER ledgercore;
```
### Windows (PowerShell)

From the repository root:
```powershell
$env:LEDGER_DB_URL = "jdbc:postgresql://localhost:5432/ledgercore"
$env:LEDGER_DB_USER = "ledgercore"
$env:LEDGER_DB_PASSWORD = "your-local-password"
.\mvnw.cmd clean test
.\mvnw.cmd spring-boot:run
```
### Linux/macOS (Bash)

From the repository root:

```bash
export LEDGER_DB_URL="jdbc:postgresql://localhost:5432/ledgercore"
export LEDGER_DB_USER="ledgercore"
export LEDGER_DB_PASSWORD="your-local-password"
./mvnw clean test
./mvnw spring-boot:run
```

The first run needs Maven Central access. The application binds to localhost on 8080 by default. Check `http://127.0.0.1:8080/actuator/health`. Provision separate local USER and ADMIN bearer credentials using [the authentication guide](docs/AUTHENTICATION.md). All other non-allowlisted routes are denied. Flyway applies and validates V1 (reference data), V2 (sealed funding ledger), V3 (atomic user transfers), V4 (durable idempotency), V5 (compensating reversals), V6 (API identities), and V7 (transactional outbox). Startup should fail if the DB is unavailable or credentials are misconfigured. Set LEDGER_OUTBOX_ENABLED=true to enable the local receipt worker; enqueue is always active. See [outbox and operational telemetry](docs/OUTBOX.md).

Never commit your password; `.env.example` is illustrative and **not loaded automatically**. Use shell environment variables. Configure `LEDGER_PORT` for a port conflict.

Open the [local dashboard](http://127.0.0.1:8080/dashboard/index.html) using the [demonstration guide](docs/DASHBOARD.md).

## Performance benchmark

Run the opt-in [PostgreSQL benchmark](docs/BENCHMARK.md) on a dedicated test database; report completed calls/s, unique commits/s, and P50/P95/P99 per scenario, each with correctness assertions. See [security review](docs/SECURITY_REVIEW.md). These are local service-call results, not production TPS claims.

Local Windows benchmark (2 logical processors, JDK 25.0.1, PostgreSQL 17.12, 256 calls per batch, two trials):

| Workload | Calls/s range | Unique commits/s range |
|---|---:|---:|
| Disjoint, 1 worker | 59.43–87.43 | 59.43–87.43 |
| Disjoint, 4 workers | 117.42–146.49 | 117.42–146.49 |
| Contended source, 4 workers | 88.82–126.25 | 44.41–63.12 |
| Identical key, 4 workers | 424.58–867.79 | 1.66–3.39 |

Eight batches: 2,048 timed calls, 1,282 distinct commits/events, 510 matching successful replays, 256 expected rejections, zero independent reconciliation discrepancies. [Raw Windows measurements](docs/evidence/phase6-windows-benchmark.json). Worker delivery and HTTP overhead are outside the benchmark.

## Verification

The recorded release verification completed with the following results. Java tests reported zero failures, errors or skips.

| Suite | Passed |
|---|---:|
| Java unit tests | 43/43 |
| Real PostgreSQL integration tests | 174/174 |
| **Java total** | **217/217** |
| Frontend model tests (separate Node.js run) | 4/4 |

The real PostgreSQL suite covers:

- Atomic funding and transfers, database constraints, rollback and deferred commit failures.
- Concurrent spending, lock contention, opposite-direction transfers and overlapping funding.
- Durable idempotency, concurrent duplicate requests, conflicting payloads and replay across JVMs.
- Immutable compensating reversals and independent reconciliation of balances and journals.
- Authenticated HTTP requests, account ownership, role isolation and credential rotation.
- Transactional outbox recovery, durable receipts and operational telemetry.

A separate restricted-role deployment smoke test verified persistence across application and PostgreSQL restarts. See the [test report](docs/TEST_REPORT.md) for recorded evidence and limitations.

### Run the tests and benchmark

Create a separate disposable database using a dedicated migration-capable role (replace the illustrative password):

```sql
CREATE ROLE ledgercore_test LOGIN PASSWORD 'replace-with-test-password';
CREATE DATABASE ledgercore_test OWNER ledgercore_test;
```

**Windows (PowerShell)**

```powershell
$env:LEDGER_DB_URL = "jdbc:postgresql://localhost:5432/ledgercore_test"
$env:LEDGER_DB_USER = "ledgercore_test"
$env:LEDGER_DB_PASSWORD = "your-test-password"
.\mvnw.cmd clean test
.\mvnw.cmd -Ppostgres-it clean verify
node --test src/test/frontend/dashboard-model.test.mjs
# Optional benchmark
.\mvnw.cmd -Ppostgres-it '-Dit.test=LedgerBenchmark' '-Dledger.benchmark=true' verify
Get-Content target/ledger-benchmark.json
```

**Linux/macOS (Bash)**

```bash
export LEDGER_DB_URL="jdbc:postgresql://localhost:5432/ledgercore_test"
export LEDGER_DB_USER="ledgercore_test"
export LEDGER_DB_PASSWORD="your-test-password"
./mvnw clean test
./mvnw -Ppostgres-it clean verify
node --test src/test/frontend/dashboard-model.test.mjs
# Optional benchmark
./mvnw -Ppostgres-it -Dit.test=LedgerBenchmark -Dledger.benchmark=true verify
cat target/ledger-benchmark.json
```

Node.js is required only for the frontend model tests. The PostgreSQL profile checks the resolved connection URL and requires the database name `ledgercore_test`. Tests and benchmarks retain immutable simulated history; never use a production or shared database. Reconciliation fault tests temporarily disable selected guards inside rollback-only transactions as the migration owner. Unit tests alone do not establish database locking or transaction correctness. Read benchmark output only after a successful build; see the [benchmark guide](docs/BENCHMARK.md) for measurement controls.

## Engineering documentation
- [Architecture](ARCHITECTURE.md)
- [Accounting model](docs/ACCOUNTING_MODEL.md)
- [Transaction guarantees and risks](docs/TRANSACTION_GUARANTEES.md)
- [Database role boundaries](docs/DATABASE_ROLES.md)
- [API](docs/API.md)
- [Outbox and observability](docs/OUTBOX.md)
- [Local authentication and provisioning](docs/AUTHENTICATION.md)
- [Test report](docs/TEST_REPORT.md)
- [Benchmark methodology and results](docs/BENCHMARK.md)
- [Deployment and operations](docs/DEPLOYMENT.md)
- [Release gate](docs/RELEASE.md)
- [Roadmap](ROADMAP.md)
