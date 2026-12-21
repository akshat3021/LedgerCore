# LedgerCore

A simulated financial transaction-processing engine, built as a modular Java/Spring Boot application with PostgreSQL. The goal is to demonstrate measurable database correctness: balanced journals, atomic transfers, concurrency-safe balances, durable idempotency, compensating reversals and reconciliation.

**Version:** [v0.1.0](https://github.com/akshat3021/LedgerCore/releases/tag/v0.1.0) — completed local portfolio simulator. No real money or public deployment. [Project state](PROJECT_STATE.md) · [Architecture](ARCHITECTURE.md) · [Release guide](docs/RELEASE.md).

## Engineering highlights

- PostgreSQL-enforced balanced double-entry journals and atomic, concurrency-safe transfers.
- Durable idempotency with exact request replay, immutable compensating reversals and independent reconciliation.
- Transactional outbox with leased retries, deduplicated local receipts and operational telemetry.
- Authenticated USER/ADMIN API and browser console, with account ownership enforced server-side.
- Reproducible PostgreSQL integration tests, measured service-call benchmarks and optional local Compose deployment.

## Dashboard walkthrough

Real screenshots from the owner’s Windows/PostgreSQL demonstration on 21 December 2026 (Phase 5; dashboard unchanged in v0.1.0). Browser chrome and the taskbar were cropped; app content was not altered. All amounts are simulated INR.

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

To reproduce the walkthrough, follow [local setup](#run-locally-windows) and the [dashboard demonstration guide](docs/DASHBOARD.md). A recorded demo is deferred; there is no hosted public instance.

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

Use the [deployment guide](docs/DEPLOYMENT.md) for a loopback-only Compose deployment with persistent PostgreSQL, one-shot migrations, distinct runtime credentials and restart smoke. Docker is optional; on a low-memory laptop use the native instructions below.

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

Owner Windows benchmark (2 logical processors, JDK 25.0.1, PostgreSQL 17.12, 256 calls per batch, two trials):

| Workload | Calls/s range | Unique commits/s range |
|---|---:|---:|
| Disjoint, 1 worker | 59.43–87.43 | 59.43–87.43 |
| Disjoint, 4 workers | 117.42–146.49 | 117.42–146.49 |
| Contended source, 4 workers | 88.82–126.25 | 44.41–63.12 |
| Identical key, 4 workers | 424.58–867.79 | 1.66–3.39 |

Eight batches: 2,048 timed calls, 1,282 distinct commits/events, 510 matching successful replays, 256 expected rejections, zero independent reconciliation discrepancies. [Raw Windows measurements](docs/evidence/phase6-windows-benchmark.json). Worker delivery and HTTP overhead are outside the benchmark.

## Verification

Windows release build passed 43 unit and 174 real PostgreSQL integration tests (217 total), zero failures/errors/skipped. Hosted CI #25/#26 green on the Phase 7 feature checkpoint, with regression/frontend and deployment jobs configured. Native restricted-role restart smoke passed separately. See [test report](docs/TEST_REPORT.md) for evidence and limitations.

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
- [Benchmark methodology and results](docs/BENCHMARK.md)
- [Deployment and operations](docs/DEPLOYMENT.md)
- [Release gate](docs/RELEASE.md)
- [Roadmap](ROADMAP.md)

If C: has limited space, install the JDK/PostgreSQL on a drive with sufficient free storage. Maven downloads dependencies on the first build; optionally use `-Dmaven.repo.local=F:\MavenRepository` (adjust path) and set `MAVEN_USER_HOME` to a directory on that drive for the wrapper distribution. A full JDK 21–25 is required for the normal build; the compiler targets Java 21.
