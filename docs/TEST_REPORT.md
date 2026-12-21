# Phase 0 verification report — 2026-12-18

## Environment
Linux amd64 workspace; OpenJDK runtime 21.0.13.1 (jdk.compiler module present; no javac launcher or ct.sym release-symbol archive); Maven Wrapper 3.3.2 / Apache Maven 3.9.11; Spring Boot 3.5.16; PostgreSQL 17.6 native server binaries in a temporary isolated cluster, TCP loopback only. Docker, preinstalled Maven and PostgreSQL executables were absent. Real database testing did not use H2, mocks or Docker. The actual JDBC integration connected to PostgreSQL. Database test role was isolated and privileged for migrations, not a production least-privilege role.

## Final recorded run
After resolving temporary network proxy and CA trust problems without disabling TLS verification, and configuring Mockito's subclass mock maker in test scope to avoid failed JVM instrumentation initialization, ran from repository root with test-only DB environment variables:
```bash
./mvnw -o -B -Ppostgres-it -Dmaven.compiler.release= -Dmaven.compiler.source=21 -Dmaven.compiler.target=21 clean verify
```
This uses Java 21 compiler source/target in the sandbox because release-symbol metadata is absent. The repository intentionally retains standard Java 21 release compilation for full JDK 21 on Windows and CI. That default compilation remains to be checked on a full JDK. Initial default compile failed for missing release metadata; first integration run booted and migrated but four test cases errored on Mockito attachment. These are superseded by the final run, not concealed.

| Suite | Run | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| MonetaryPolicyTest (Surefire) | 16 | 16 | 0 | 0 | 0 |
| FoundationPostgresIT (Failsafe) | 4 | 4 | 0 | 0 | 0 |
| Total | 20 | 20 | 0 | 0 | 0 |

Maven: BUILD SUCCESS, 25.883 s (cached dependencies; not a performance benchmark). Enforcer checks passed. Spring Boot executable JAR generated. PostgreSQL startup: Flyway validated and applied V1 to a fresh schema. Confirmed one INR currency row at scale 2, one successful Flyway version-1 record, DB rejected USD insert and invalid scale update. HTTP health returned 200 without components/details; account route, admin environment endpoint and attempted transfer route returned 403.

## Packaged artifact smoke check
Started the actual repackaged JAR with Java 21 and a restarted temporary PostgreSQL instance using the previously migrated database:
- Flyway validated 1 migration, found schema version 1 and reported no migration necessary.
- Application started successfully; GET /actuator/health returned HTTP 200 and {"status":"UP"}.
- GET /actuator/env returned HTTP 403.
- Application and DB shut down cleanly.

Maven wrapper distribution obtained from official Apache Maven Central release archive. Checked SHA-512 against upstream, pinned ZIP SHA-256 in wrapper properties. Windows wrapper included; Windows invocation not tested here.

## Explicitly not verified
Normal release compilation on a complete JDK 21; Windows installation or CI hosted workflow execution; monetary journal balancing, ledger-row sealing, transfer atomicity, concurrent spend, idempotency, rollback, reversals, reconciliation, authorization of real users, outbox, performance. No financial records have been created. No security or production-readiness claim. Scenarios A–H remain future phase gates.

## Phase 0 — owner and hosted verification, 2026-12-19
Owner terminal output: Windows, JDK 25.0.1, Maven 3.9.11, Java release 21 compilation, PostgreSQL 17.12; `mvnw.cmd -U -Ppostgres-it clean verify` passed 16 unit and 4 integration cases (20 total), no failures/errors/skips. Java enforcer now accepts JDK 21–25. User-provided GitHub Actions screenshot showed successful run #3 after restoring wrapper executable permission, commit `3373dec`. Original Phase 0 sandbox limitation was resolved on the owner/CI baseline.

# Phase 1A verification — 2026-12-20

Baseline cloned from GitHub `main`: `3373dec1f49043b7324db418c5e08aa84f0ced7b`. V1 SQL and Maven POM unchanged from that commit. Linux amd64, OpenJDK runtime/compiler module 21.0.13.1, Maven 3.9.11, Spring Boot 3.5.16, real PostgreSQL 17.6 (native temporary loopback-only cluster, no Docker/H2). All records simulated.

Actual sandbox command (Maven installed from the same pinned version, local dependency cache, explicit compiler workaround because the runtime lacks ct.sym):
```bash
mvn -Dmaven.repo.local=<temporary-cache> -o -B -Ppostgres-it \
  -Dmaven.compiler.release= -Dmaven.compiler.source=21 -Dmaven.compiler.target=21 clean verify
```
One initial offline attempt could not resolve uncached Maven Clean Plugin; subsequent download through workspace proxy with CA verification resolved it. No code or DB failure was hidden. The upgraded DB originally had only V1 installed; Flyway validated and applied V2, then 55 tests passed. The same 55-case suite passed on fresh V1+V2 install and on a repeated run as non-superuser schema owner. The final change added redirected URL safety and concurrent funding with the same recipient. Final full verification on the migrated, non-superuser-owned DB:

| Suite | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| MonetaryPolicyTest | 16 | 0 | 0 | 0 |
| TestDatabaseGuardTest | 12 | 0 | 0 | 0 |
| FoundationPostgresIT | 4 | 0 | 0 | 0 |
| LedgerSchemaPostgresIT | 27 | 0 | 0 | 0 |
| Total | 59 | 0 | 0 | 0 |

Maven BUILD SUCCESS, 28.389 s (cached local run, not a benchmark). Verification checks covered migration version and reserve, exact sealed FUND journal, missing journal/draft rejection specifically at COMMIT, six malformed posting templates, wrong account type, directly inserted posted journal, edits/deletes/reseal/late append, projection edits, reserve uniqueness, owner/currency/amount/kind constraints, duplicate posting, rollback after seal, competing funding on the shared reserve including same recipient, and independent balance derivation. The final suite reused the migrated test DB containing earlier immutable test history and verified no duplicate reserve or migration.

## Optional privilege smoke (separate from test counts)
A separate temporary cluster had a non-superuser migration identity and fresh non-superuser runtime role. Applied `docs/sql/runtime-grants.sql` as migration owner and connected as runtime for `docs/sql/runtime-role-smoke.sql`. One funding operation committed. Runtime denied direct balance update, posting deletion, journal timestamp change, truncate and schema alteration. Post-commit comparison against ledger-derived view reported no mismatches. This is PostgreSQL role evidence, not HTTP authorization or production configuration.

## Scope and outstanding verification
No Phase 1A Windows or hosted CI run yet; requires full JDK 21–25 without compiler override, owner's PostgreSQL 17.12 and dedicated ledgercore_test DB. Test DB guard checks ordinary configured URLs, not a sandbox against arbitrary custom code/data source configuration. Owner/admin can bypass DDL/trigger protection; production separation not deployed. FUND only; no transfer, withdrawals, reversal, 100-client double-spending test, idempotency, full reconciliation job, event processing, auth or benchmark claims. No real money. Do not advance before owner verification.

Expected owner command with ledgercore_test credentials set: `mvnw.cmd -Ppostgres-it clean verify`.

## Phase 1A — owner and hosted verification, 2026-12-20

Owner Windows screenshot showed `mvnw.cmd -Ppostgres-it clean verify`, 31 PostgreSQL integration tests (Foundation 4; LedgerSchema 27), zero failures/errors/skips and BUILD SUCCESS. GitHub Actions screenshot showed runs #5 on main and #6 for phase-1a successful at `ac87d20`. These owner/CI results supersede the outstanding Phase 1A verification note above.

# Phase 1B verification — 2026-12-20

Exact baseline: `ac87d2042f587d167b9b2b72f0a8b62734191a5f`. V1/V2, POM and CI unchanged. Environment: Linux amd64, Java runtime/compiler module 21.0.13.1, Maven 3.9.11, real PostgreSQL 17.6, isolated loopback test cluster, non-superuser migration owner. No H2 or database mocks.

Actual full-suite command with test-only LEDGER_DB_URL, LEDGER_DB_USER and LEDGER_DB_PASSWORD set:
```bash
mvn -Dmaven.repo.local=<temporary-cache> -o -B -Ppostgres-it \
  -Dmaven.compiler.release= -Dmaven.compiler.source=21 -Dmaven.compiler.target=21 clean verify
```

| Suite | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| MonetaryPolicyTest | 16 | 0 | 0 | 0 |
| TestDatabaseGuardTest | 12 | 0 | 0 | 0 |
| FoundationPostgresIT | 4 | 0 | 0 | 0 |
| LedgerSchemaPostgresIT | 27 | 0 | 0 | 0 |
| LedgerServicePostgresIT | 24 | 0 | 0 | 0 |
| Total | 83 | 0 | 0 | 0 |

Both full runs passed: previously migrated V2 database (44.056 s), fresh database applying V1+V2 (42.948 s). Flyway validation and Boot executable packaging succeeded. Times are cached local verification runs, not benchmarks. New service coverage: zero-balance account creation and readback, same-owner account independence, reserve lookup, invalid amounts/currencies and identifiers, exact durable receipt/postings, repeated funding semantics, rollback of account creation plus funding, rollback of existing-account updates, partial SQL rejection, deferred commit rejection after a service seal, overlapping funding and independent projection verification.

## Separate runtime-role check

After fresh full verification, the role grants script ran as non-superuser migration owner. The existing runtime smoke ran as non-superuser ledgercore_runtime: one funding operation, five privilege denials, independent post-commit balance comparison. With runtime credentials and SPRING_FLYWAY_ENABLED=false, the already compiled service suite was repeated:
```bash
mvn -Dmaven.repo.local=<temporary-cache> -o -B -Ppostgres-it \
  -Dit.test=LedgerServicePostgresIT failsafe:integration-test failsafe:verify
```
24/24 passed (25.260 s), zero failures/errors/skips. This is a separate repeat, not an additional 24 unique test cases. See [filtered verification output](evidence/phase1b-verification.txt).

## Pending

The sandbox compiler uses explicit Java 21 source/target because ct.sym is absent. Standard release compilation and the Phase 1B Windows/CI run remain pending. Repeated funding is not idempotent, owner/actor metadata is not authentication, and transfer safety, reversals, reconciliation jobs, public financial APIs and production deployment are not implemented. No benchmark or real-money claim.

Owner: use the dedicated ledgercore_test database and run `mvnw.cmd -Ppostgres-it clean verify` (expected 28 unit + 55 integration).

## Phase 1B — owner and hosted verification, 2026-12-20
Owner Windows `mvnw.cmd -Ppostgres-it clean verify` screenshot showed all 55 integration cases passed, no failures/errors/skips, BUILD SUCCESS (2:56). GitHub Actions screenshot showed successful runs #7 (main) and #8 (phase-1b) at `ea5f685`. This supersedes Phase 1B's pending owner/CI note.

# Phase 2A verification — 2026-12-20

Exact baseline: `ea5f685e1c46881bbb0d58e7ddbd34891c2a46be`. V1/V2, POM, wrapper and CI unchanged. Linux amd64, Java compiler/runtime module 21.0.13.1, Maven 3.9.11, PostgreSQL 17.6 (native loopback-only disposable clusters), non-superuser migration owner. No H2 or database mocks.

Actual command, with dedicated ledgercore_test connection variables:
```bash
mvn -Dmaven.repo.local=<temporary-cache> -o -B -Ppostgres-it \
  -Dmaven.compiler.release= -Dmaven.compiler.source=21 -Dmaven.compiler.target=21 clean verify
```

First upgrade run: Flyway applied only V3 to the prior Phase 1B database containing committed funding history; 28 unit and 78 integration cases (106 total) passed. All earlier funding/schema cases passed against the extended seal. Subsequently added a test that observes a PostgreSQL session blocked on the first transfer's database lock, then verifies insufficient funds after the first transfer commits to a different destination.

Final fresh database run: Flyway applied V1–V3; executable Boot JAR built; all tests below passed (58.315 s, not a benchmark).

| Suite | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| MonetaryPolicyTest | 16 | 0 | 0 | 0 |
| TestDatabaseGuardTest | 12 | 0 | 0 | 0 |
| FoundationPostgresIT | 4 | 0 | 0 | 0 |
| LedgerSchemaPostgresIT | 27 | 0 | 0 | 0 |
| LedgerServicePostgresIT | 24 | 0 | 0 | 0 |
| TransferPostgresIT | 24 | 0 | 0 | 0 |
| Total | 107 | 0 | 0 | 0 |

Transfer coverage: exact receipt and two postings; exact-balance spend; insufficient funds leaves no transaction/journal/posting; invalid input and account types; outer rollback after seal; partial SQL failure; nine direct invalid transfer templates/commit failures; eight competing spends of 100 from balance 300 (three commit, five reject); observed real blocked session rejecting after the other transaction commits; 40 opposite-direction transfers over two threads; simultaneous funding and transfer; independent derived balance and reserve/claims comparison. These are correctness cases, not throughput measurements. A receiver-cap boundary is protected by the locked check and existing balance invariant; this suite did not saturate the aggregate reserve cap.

The sandbox compiler needs explicit source/target 21 because its runtime lacks ct.sym. Default release build still requires Windows and CI. No automatic retry, durable idempotency, authorization, public business endpoints, reversal or 100-client stress/benchmark yet. The standard owner command is `mvnw.cmd -Ppostgres-it clean verify` (28 unit + 79 PostgreSQL integration tests).

## Restricted runtime replay (separate)
Fresh non-superuser schema owner applied runtime grants, then non-superuser ledgercore_runtime passed the existing funding smoke (five permission denials and independent projection check). An initial launcher attempt selected the PostgreSQL server archive rather than JDBC driver and failed before connecting; corrected to the cached PostgreSQL JDBC 42.7.11 JAR. With Flyway disabled and runtime credentials, ran:
```bash
mvn -Dmaven.repo.local=<temporary-cache> -o -B -Ppostgres-it \
  -Dit.test=TransferPostgresIT,LedgerServicePostgresIT failsafe:integration-test failsafe:verify
```
48/48 service tests passed, zero failures/errors/skips (55.840 s), including raw SQL rejection and observed lock wait using runtime permissions. This is a repeat of 48 unique tests, not additional cases. No production role configuration or HTTP authorization is claimed. [Filtered evidence](evidence/phase2a-verification.txt).

## Phase 2A — owner and hosted verification, 2026-12-20
Owner Windows screenshot showed 79 PostgreSQL integration cases, no failures/errors/skips and BUILD SUCCESS (10:12). GitHub Actions runs #9 (main) and #10 (phase-2a) passed at `f97e3cf`. This supersedes the Phase 2A pending verification note.

# Phase 2B verification — 2026-12-20

Exact baseline: `f97e3cf67c228fb84db279d3441014d368733b34`. V1–V3, POM, wrapper and CI unchanged. Environment: Linux amd64, Java runtime/compiler 21.0.13.1, Maven 3.9.11, PostgreSQL 17.6 native disposable loopback cluster, non-superuser migration owner. No H2 or database mocks.

Actual full command, with dedicated ledgercore_test credentials:
```bash
mvn -Dmaven.repo.local=<temporary-cache> -o -B -Ppostgres-it \
  -Dmaven.compiler.release= -Dmaven.compiler.source=21 -Dmaven.compiler.target=21 clean verify
```

Initial upgrade: Flyway validated V1–V3 and applied V4 only to the prior Phase 2A PostgreSQL database containing committed simulated funding/transfer history. 39 unit + 95 integration = 134/134 tests passed (55.485 s). The expanded test set adds concurrent rejected-request replay and a deferred commit failure after a completed claim, plus direct truncate rejection in an existing schema case.

Final expanded suite on a fresh PostgreSQL database: Flyway applied V1–V4; executable Boot JAR packaged; BUILD SUCCESS (88 s, not a benchmark).

| Suite | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| MonetaryPolicyTest | 16 | 0 | 0 | 0 |
| TestDatabaseGuardTest | 12 | 0 | 0 | 0 |
| IdempotencyPolicyTest | 11 | 0 | 0 | 0 |
| FoundationPostgresIT | 4 | 0 | 0 | 0 |
| LedgerSchemaPostgresIT | 27 | 0 | 0 | 0 |
| LedgerServicePostgresIT | 24 | 0 | 0 | 0 |
| TransferPostgresIT | 24 | 0 | 0 | 0 |
| IdempotencyPostgresIT | 18 | 0 | 0 | 0 |
| Total | 136 | 0 | 0 | 0 |

Keyed checks: funding and transfer exact replay, later balance change, payload conflicts, actor/operation/key scope and case, stable insufficient-funds rejection after funding, pre-claim validation, unexpected SQL rollback and key reuse, caller rollback, deferred commit failure, eight concurrent same-key requests (one journal), concurrent differing requests (one winner), concurrent repeated rejection, observed database unique-key wait with winner rollback and takeover, pending commit denial, invalid success fingerprint and duplicate link, terminal mutation denial, and a real balance-cap rejection using rollback-only bounded funding journals. The cap test verifies savepoint rollback and replay within its caller transaction, then rolls back the entire test; it does not leave a committed saturated reserve. Every applicable case independently checks projections versus derived balances. The restart proof uses a fixed test-only scope: it creates one receipt on a fresh database; later JVMs verify and replay that same receipt without another credit.

Normal Java release compilation remains pending owner/CI because sandbox Java has no ct.sym. No automatic retries, key expiration, authentication, HTTP business routes, reversals, reconciliation job, 100-client benchmark or production security claim. Owner verification command: `mvnw.cmd -Ppostgres-it clean verify` (39 unit, 97 integration).

## Restricted runtime replay (separate)
Fresh non-superuser schema owner applied V4 grants; non-superuser ledgercore_runtime passed funding smoke (eight privilege denials and independent projection check). With Flyway disabled and runtime credentials, executed in a new JVM:
```bash
mvn -Dmaven.repo.local=<temporary-cache> -o -B -Ppostgres-it \
  -Dit.test=IdempotencyPostgresIT,TransferPostgresIT,LedgerServicePostgresIT failsafe:integration-test failsafe:verify
```
66/66 service tests passed, zero failures/errors/skips (35.469 s). The restart case logged "replayed prior JVM receipt without another credit", verifying the database record from the previous full run. This is a repeat of 66 unique tests, not additional cases. No production role configuration or HTTP authorization is claimed. [Filtered evidence](evidence/phase2b-verification.txt).

## Phase 2B — owner and hosted verification, 2026-12-20
Owner Windows screenshot showed 97 PostgreSQL integration cases, zero failures/errors/skips and BUILD SUCCESS (3:16). GitHub Actions #11 (main) and #12 (phase-2b) passed at `bce8ea4`. This supersedes the Phase 2B pending verification note.

# Phase 3A verification — 2026-12-20

Exact baseline: `bce8ea428a153414bcdfba15b377ec00c32b4415`. V1–V4, POM, wrapper and CI unchanged. Linux amd64, Java 21.0.13.1, Maven 3.9.11, native PostgreSQL 17.6 disposable loopback clusters. Non-superuser migration owner; no mocked database or H2. Actual full command:
```bash
mvn -Dmaven.repo.local=<temporary-cache> -o -B -Ppostgres-it \
  -Dmaven.compiler.release= -Dmaven.compiler.source=21 -Dmaven.compiler.target=21 clean verify
```
Populated V4 upgrade: Flyway validated V1–V5, applied V5 only, and prior JVM's durable receipt replayed without another credit. 40 unit + 118 PostgreSQL integration = 158/158 tests passed (1:09). Subsequently added observed lock waiting and takeover after a competing reversal transaction rolls back.

Reversal coverage: exact compensating postings and unchanged original transaction, journal and postings; identical-key replay and duplicate rejection across keys/actors; distinct original IDs in fingerprints; no claim for invalid originals; durable insufficient funds and new-key success after funding; eight simultaneous different/same-key reversals; reversal racing with a competing spend; caller and deferred commit rollback; direct SQL denial for malformed compensation/link shape, unposted original, invalid kinds, FK and unique-link violations. Independent derived balances and reserve/claims comparison after applicable tests. No production authorization or reliability benchmark claimed. Reconciliation remains Phase 3B. The sandbox compiler lacks ct.sym, so Windows and CI must verify the normal release target.

Final fresh database: Flyway applied V1–V5 and built the executable Boot JAR, BUILD SUCCESS (1:20; not a benchmark).

| Suite | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| MonetaryPolicyTest | 16 | 0 | 0 | 0 |
| TestDatabaseGuardTest | 12 | 0 | 0 | 0 |
| IdempotencyPolicyTest | 12 | 0 | 0 | 0 |
| FoundationPostgresIT | 4 | 0 | 0 | 0 |
| LedgerSchemaPostgresIT | 27 | 0 | 0 | 0 |
| LedgerServicePostgresIT | 24 | 0 | 0 | 0 |
| TransferPostgresIT | 24 | 0 | 0 | 0 |
| IdempotencyPostgresIT | 18 | 0 | 0 | 0 |
| ReversalPostgresIT | 22 | 0 | 0 | 0 |
| Total | 159 | 0 | 0 | 0 |

Owner verification command: `mvnw.cmd -Ppostgres-it clean verify` (40 unit and 119 PostgreSQL integration cases).

## Restricted runtime replay (separate)
Non-superuser migration owner applied runtime grants; runtime role passed funding smoke (nine privilege denials, including reversal-link mutation) and independent projection check. With Flyway disabled and runtime credentials, the service suite is repeated with:
```bash
mvn -Dmaven.repo.local=<temporary-cache> -o -B -Ppostgres-it \
  -Dit.test=ReversalPostgresIT,IdempotencyPostgresIT,TransferPostgresIT,LedgerServicePostgresIT failsafe:integration-test failsafe:verify
```

88/88 repeated service tests passed, zero failures/errors/skips (36.917 s), including all 22 reversal cases, observed original-link contention and prior JVM receipt replay. These are repeated cases, not an additional 88 unique tests. No production deployment/authorization is claimed. [Filtered evidence](evidence/phase3a-verification.txt).

## Phase 3A — owner and hosted verification, 2026-12-21
Windows screenshot showed 119 PostgreSQL integration cases, zero failures/errors/skips and BUILD SUCCESS (9:11). GitHub Actions #13 main and #14 phase-3a green at `d5247c5`. This supersedes the pending owner/CI note.

# Phase 3B verification — 2026-12-21
Exact baseline: `d5247c5699ee77467ea9fa6d7bb644c8d05c6c3c`. No changes to migrations V1–V5, write code, dependencies/POM, wrapper or CI. Linux amd64, Java 21.0.13.1, Maven 3.9.11, native real PostgreSQL 17.6, disposable loopback test database, non-superuser migration owner. No H2 or database mocks.

```bash
mvn -Dmaven.repo.local=<temporary-cache> -o -B -Ppostgres-it \
  -Dmaven.compiler.release= -Dmaven.compiler.source=21 -Dmaven.compiler.target=21 clean verify
```

Existing populated Phase 3A V5 database: Flyway validated all five migrations and applied none. All 169 cases passed (40 unit, 129 PostgreSQL integration; 1:22). Prior JVM receipt replay passed.

New integration cases: seven reconciliation checks (valid funded/transferred/reversed ledger and zero accounts; projection drift/missing projection; invalid posting and reserve difference; invalid reversal link and fingerprint; unfinished transaction/pending claim; independent service snapshot; stable repeatable-read snapshot while another transaction commits). Privileged corruption was injected only within rollback-only test transactions, and clean reconciliation was asserted afterward. The guarded integration database is dedicated and disposable; do not run schema-owner fault injection against production/shared data.

Three reliability cases: 100 different keyed spends against a balance of 500, each amount 10, exactly 50 committed/50 insufficient funds, zero other outcomes and no overspend; replay all 100 keys and no additional transaction. 100 identical requests produce one receipt and one transaction. A real 250 ms lock timeout while a competing transaction holds the account lock produces SQLSTATE 55P03, not a domain rejection, rolls back the claim and allows the same key to succeed after releasing the lock. Each workload concludes with independent reconciliation. 12 worker threads, four-connection pool; counts are requests, not concurrent DB sessions. No throughput or latency claims.

The service is on-demand and read-only with no persistent audit table, scheduler or automatic repair. Full scans and reported findings are intentionally unbounded for the simulated ledger. All findings are critical; a clean report does not prove an owner has not manipulated mutually consistent history. No authorization or public mutations. Normal Java release compilation remains pending Windows/CI because sandbox runtime lacks ct.sym.

Final fresh database: Flyway applied V1–V5; executable Boot JAR built; BUILD SUCCESS (1:38).

| Suite | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| MonetaryPolicyTest | 16 | 0 | 0 | 0 |
| TestDatabaseGuardTest | 12 | 0 | 0 | 0 |
| IdempotencyPolicyTest | 12 | 0 | 0 | 0 |
| FoundationPostgresIT | 4 | 0 | 0 | 0 |
| LedgerSchemaPostgresIT | 27 | 0 | 0 | 0 |
| LedgerServicePostgresIT | 24 | 0 | 0 | 0 |
| TransferPostgresIT | 24 | 0 | 0 | 0 |
| IdempotencyPostgresIT | 18 | 0 | 0 | 0 |
| ReversalPostgresIT | 22 | 0 | 0 | 0 |
| ReconciliationPostgresIT | 7 | 0 | 0 | 0 |
| ReliabilityPostgresIT | 3 | 0 | 0 | 0 |
| Total | 169 | 0 | 0 | 0 |

Owner verification: `mvnw.cmd -Ppostgres-it clean verify` (40 unit + 129 PostgreSQL integration).

## Restricted runtime replay
The separate non-superuser runtime role receives only the existing V5 grants. Run the nine-denial smoke as before. Repeat reliability and the three non-corruption reconciliation cases with Flyway disabled:
```bash
mvn -Dmaven.repo.local=<temporary-cache> -o -B -Ppostgres-it \
  '-Dit.test=ReliabilityPostgresIT,ReconciliationPostgresIT#healthyLedgerIncludesFundingTransferReversalAndZeroAccounts+serviceUsesIndependentCommittedSnapshotOutsideCallerWrites+consistentSnapshotRemainsStableWhileAnotherTransactionCommits' \
  failsafe:integration-test failsafe:verify
```
The four corruption tests intentionally require migration-owner privileges and are excluded from the runtime repeat. No new runtime grants are needed.

Initial restricted-runtime repeat: 5/6 passed; the 12-worker competing-spend case hit a genuine HikariPool SQLTransientConnectionException after 5004 ms (4 active, 0 idle, 5 waiting). This was an infrastructure failure, not a business rejection or a permission denial. The three non-corruption reconciliation cases passed. No application pool/timeout settings changed. The deterministic correctness harness now uses four worker threads (one per configured pool connection), still submits all 100 requests and still asserts exact domain outcomes. This bounds connection acquisition pressure rather than claiming successful overload handling. Final verification below distinguishes the revised harness.

Final revised four-worker harness: repeated full clean verify against the populated V5 database, including the data retained from the initial restricted-role attempt. All 169 cases passed (40 unit, 129 PostgreSQL), zero failures/errors/skips, BUILD SUCCESS (1:01). The earlier fresh installation passed the original 12-worker harness; no production code changed between those runs.

Final restricted runtime repeat with four workers: 6/6 passed, zero failures/errors/skips, BUILD SUCCESS (56.879 s). These are repeat cases, not additional unique tests. The existing V5 runtime grants and nine privilege denials also passed. [Filtered evidence](evidence/phase3b-verification.txt).

# Phase 4A verification — 2026-12-21

Base: accepted Phase 3B `81cef7bab20767c1cdffa4873c0a2f8fab60c277`, main and phase-3b. Owner Windows 129 integration tests passed, CI #15/#16 green. No owner Phase 4A verification yet.

Actual sandbox: PostgreSQL 17.6, Maven 3.9.11 offline cache, OpenJDK 21.0.13.1, native loopback PostgreSQL, non-superuser migration owner, dedicated ledgercore_test. Sandbox JDK lacks ct.sym; use the documented source/target workaround (no project POM change):
```bash
mvn -Dmaven.repo.local=<temporary-cache> -o -B -Ppostgres-it \
  -Dmaven.compiler.release= -Dmaven.compiler.source=21 -Dmaven.compiler.target=21 clean verify
```

Initial upgrade from populated V5: Flyway validated six migrations, applied only V6; 40 unit + 150 integration, BUILD SUCCESS (1:18), no failures/errors/skips. Three further security cases then added (duplicate Authorization headers, V6 invalid/duplicate credential constraints, recipient validation and actor-scoped same keys). Fresh installation with final source: Flyway applied V1–V6, executable Boot JAR built, BUILD SUCCESS (1:32).

| Suite | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| MonetaryPolicyTest | 16 | 0 | 0 | 0 |
| TestDatabaseGuardTest | 12 | 0 | 0 | 0 |
| IdempotencyPolicyTest | 12 | 0 | 0 | 0 |
| FoundationPostgresIT | 4 | 0 | 0 | 0 |
| LedgerSchemaPostgresIT | 27 | 0 | 0 | 0 |
| LedgerServicePostgresIT | 24 | 0 | 0 | 0 |
| TransferPostgresIT | 24 | 0 | 0 | 0 |
| IdempotencyPostgresIT | 18 | 0 | 0 | 0 |
| ReversalPostgresIT | 22 | 0 | 0 | 0 |
| ReconciliationPostgresIT | 7 | 0 | 0 | 0 |
| ReliabilityPostgresIT | 3 | 0 | 0 | 0 |
| SecureApiPostgresIT | 24 | 0 | 0 | 0 |
| Total | 193 | 0 | 0 | 0 |

New tests use actual HTTP on a random port, random per-test principal tokens stored as SHA-256 digests in real PostgreSQL. Verify missing/invalid/duplicate header, Basic/cookie/query auth denial, disable and rotate with immutable receipt replay, V6 constraints, disjoint admin/user methods, unknown routes, owner spoofing, lists/pagination, private and missing ID responses, source authorization before claim/replay, destination validation, same key for distinct authenticated actors, participant transaction/journal/history, admin funding/reversal/reconciliation, rejection replay after funding, 11 invalid JSON amount shapes, missing/bad keys, unknown actor field, duplicate JSON keys and trailing data. Existing 129 integration cases remain unchanged and passed.

Restricted role: on final fresh database, execute runtime-grants.sql as migration owner and runtime-role-smoke.sql as distinct verified non-superuser ledgercore_runtime. Credential lookup and twelve privilege denials passed, plus independent balance check. Provision three temporary identities as owner using random tokens and digest-only SQL. Run built JAR with runtime role and SPRING_FLYWAY_ENABLED=false on loopback; separate HTTP client performed 15 successful assertions (health, unauthorized, create Alice/Bob, deny user funding, admin funding, deny foreign source, authorized transfer and identical replay, participant journal, deny foreign balance, admin reversal, both restored balances, consistent reconciliation). No raw tokens in evidence. These checks are supplementary smoke assertions, not additional JUnit cases.

No rate limit, payload-size or public-deployment claim. V1–V5, account/ledger writers, POM, wrappers and CI unchanged. Normal Java release compilation and hosted CI pending owner. See [filtered evidence](evidence/phase4a-verification.txt).

Owner: from F:\LedgerCore with the dedicated test database variables configured, run `mvnw.cmd -Ppostgres-it clean verify`. Expected 40 unit and 153 integration (193 total). Review changes, wait for green main/tag CI before acceptance.

# Phase 4B verification — 2026-12-21

Baseline: main and phase-4a verified at `fb55e176ffe72e651f852d84c0f2de4f7a4123cb`. Owner shared hosted CI #17/#18 successful; no separate Windows Phase 4A test log in the chat. Phase 4B not committed/pushed.

Sandbox: native PostgreSQL 17.6 on loopback, dedicated ledgercore_test, non-superuser migration owner, Maven 3.9.11 offline cache, OpenJDK 21.0.13.1. Sandbox JDK lacks ct.sym, so the existing source/target workaround is used without changing the POM.
```bash
mvn -Dmaven.repo.local=<temporary-cache> -o -B -Ppostgres-it \
  -Dmaven.compiler.release= -Dmaven.compiler.source=21 -Dmaven.compiler.target=21 clean verify
```
Populated V6 upgrade validated all seven migrations, applied only V7, and passed 212 tests in 1:02. Backfill and all new journals checked for exact one event and original timestamps. Final fresh installation applied V1–V7 and passed 212 tests in 1:02, including a revised deterministic retry timing assertion (no production code changed after upgrade). Zero failures/errors/skips in both.

| Suite | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| MonetaryPolicyTest | 16 | 0 | 0 | 0 |
| TestDatabaseGuardTest | 12 | 0 | 0 | 0 |
| IdempotencyPolicyTest | 12 | 0 | 0 | 0 |
| FoundationPostgresIT | 4 | 0 | 0 | 0 |
| LedgerSchemaPostgresIT | 27 | 0 | 0 | 0 |
| LedgerServicePostgresIT | 24 | 0 | 0 | 0 |
| TransferPostgresIT | 24 | 0 | 0 | 0 |
| IdempotencyPostgresIT | 18 | 0 | 0 | 0 |
| ReversalPostgresIT | 22 | 0 | 0 | 0 |
| ReconciliationPostgresIT | 7 | 0 | 0 | 0 |
| ReliabilityPostgresIT | 3 | 0 | 0 | 0 |
| SecureApiPostgresIT | 25 | 0 | 0 | 0 |
| OutboxPostgresIT | 18 | 0 | 0 | 0 |
| Total | 212 | 0 | 0 | 0 |

New integration cases:
- One event per posted journal and V7 backfill; fund/transfer/reversal with replay, rejection and account creation; outer rollback and uncommitted invisibility to another connection; actual enqueue failure rolls back financial and idempotency writes.
- Distinct competing claims, SKIP LOCKED while a separate connection holds a row, receipt prerequisite to ack, expired/stale lease fencing, repeated delivery and crash-before-ack recovery.
- Bounded backoff and fifth-attempt failure, final expired lease with/without receipt, ambiguous successful delivery resolution, actual receipt insert failure via temporary constraint with measured failure counter and later retry, bounded poll, operational snapshot, immutable terminal records and receipts.
- Real HTTP admin monitoring access, USER/anonymous denial, bounded recent list and no lease token exposure.
- Fault injection uses guarded disposable DB constraints removed in finally. Lease and retry timestamps are moved explicitly in tests to exercise timeout/recovery without wall-clock waiting (not a claim that a process crash was injected at every stage). Background schedule is forced off for isolation.

DB privilege smoke as distinct non-superuser ledgercore_runtime after owner applies V7 grants: atomic event from raw SQL funding, principal SELECT, 18 denied operations (six additional outbox event/receipt restrictions) and independent projection check passed.

Restricted runtime two-process HTTP smoke: run final built Boot JAR at loopback port 18084 with SPRING_FLYWAY_ENABLED=false, LEDGER_DB_USER=ledgercore_runtime, provision two temporary principals using digest-only SQL as migration owner. Start process 1 with LEDGER_OUTBOX_ENABLED=false. Verify admin snapshot, unauthenticated and USER denials, create user account, fund 100 minor units and replay identical request; recent event shows PENDING with zero attempts. Stop process 1 gracefully. Start process 2 with LEDGER_OUTBOX_ENABLED=true and same database, poll admin snapshot and event list until DELIVERED. Assert current JVM polls >0, exactly one delivery attempt, one event and one receipt via runtime SQL, unchanged account balance of 100, clean independent reconciliation. Passed. This is actual restart after committed enqueue, not a forced crash while a lease is held; expired/in-flight and receipt-before-ack recovery were exercised by the integration tests. No external publisher/broker or exactly-once networking claim.

See [filtered evidence](evidence/phase4b-verification.txt). Existing V1–V6, Java ledger/account service writers, POM, wrappers and CI unchanged. Owner normal Java release compilation and hosted CI pending. No live deployment, performance benchmark or real money.

Owner: execute `mvnw.cmd -Ppostgres-it clean verify` with the dedicated test DB variables. Expected 40 unit + 172 integration. Review changes and wait for green main/tag CI before acceptance.

## Phase 5 — local developer dashboard (2026-12-21)

Baseline: owner-confirmed Phase 4B Windows 172 integration tests and green main/tag CI at cc7ca4f. Existing ledger/outbox implementations, migrations V1–V7, dependencies and CI are unchanged. Real populated PostgreSQL V7 verification on the sandbox with Java 21 source/target fallback (missing ct.sym):

| Suite | Run | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| Surefire Java unit | 40 | 40 | 0 | 0 | 0 |
| Failsafe real PostgreSQL integration | 174 | 174 | 0 | 0 | 0 |
| Node frontend model | 4 | 4 | 0 | 0 | 0 |

Maven BUILD SUCCESS (4:46, not a benchmark). New HTTP tests verify the four public assets and CSP, denial of unrelated paths and write methods, authenticated session identity/role only, no cookie and anonymous denial. Frontend tests verify exact integer boundaries, formatted paise, frozen key and serialized payload, and comparison of responses without treating ambiguous responses as committed.

The repackaged JAR started on a separate fresh PostgreSQL database, migrated V1–V7, returned health UP, and restarted under a granted non-superuser runtime role with the worker enabled. Full browser smoke was attempted but the Chromium wrapper's executable and the Playwright browser binary were absent. No browser UX, end-to-end UI or layout validation claimed. The owner must follow the [dashboard guide](DASHBOARD.md), including role switching, exact replay, journal, reconciliation and outbox, before Phase 5 acceptance. Full fresh-schema Maven run was not repeated because no migrations changed. See [verification evidence](evidence/phase5-verification.txt). Normal release compile and hosted CI remain owner gates.
Owner verification - 2026-12-21
Windows Maven BUILD SUCCESS: 174 integration tests passed.
Desktop dashboard: USER and ADMIN authenticat
Failures: 0, Errors: 0, Skipped: 0.
Desktop dashboard: USER and ADMIN authentication verified.
Funding, transfer, concurrent replay and reversal verified.
Final balances restored to INR 1000 and INR 0.
Reconciliation: 3 accounts, 3 transactions, 0 discrepancies.
Outbox: 3 delivered events, 3 receipts, 0 failures.Hosted CI acceptance pending.


## Phase 6 — regression, benchmark and security verification (2026-12-21)

Phase 5 accepted: Windows 174 integration tests passed (6:13); owner desktop walkthrough verified USER/ADMIN, funding and transfer replay, balanced journal, reversal, restored balances and three event receipts. Main/tag CI #21/#22 green at 4c6d6a8; remote main and peeled tag matched. This supersedes the earlier pending Phase 5 owner checks. Mobile layout and cross-user browser demonstration were not verified; HTTP authorization remains tested.

Sandbox: Linux amd64, AMD EPYC 7763 exposed CPU model, JVM reports 9 available processors; PostgreSQL 17.6 and Java 21.0.13.1; Maven 3.9.11 offline. Temporary loopback native PostgreSQL database and non-superuser migrator. Processor/memory allocation and host contention are not controlled. Missing ct.sym requires sandbox source/target fallback; normal release compile remains the owner gate.

```bash
mvn -o -B -Ppostgres-it -Dmaven.compiler.release= -Dmaven.compiler.source=21 -Dmaven.compiler.target=21 clean verify
mvn -o -B -Ppostgres-it -Dmaven.compiler.release= -Dmaven.compiler.source=21 -Dmaven.compiler.target=21 -Dit.test=LedgerBenchmark -Dledger.benchmark=true verify
node --test src/test/frontend/dashboard-model.test.mjs
```

Fresh V1–V7 migration and full regression: 43 Java unit tests (including 3 metrics tests), 174 PostgreSQL integration tests, 0 failures/errors/skips, Maven BUILD SUCCESS (1:02). Four frontend unit tests passed separately. Explicit benchmark invocation: one Failsafe test passed (1:01 overall including compilation, unit tests and application startup; not measured service time). No benchmark runs in normal CI. Runtime grants and smoke executed as distinct non-superuser roles; 18 privilege denials, atomic event and independent projection check passed.

The measured workload started on the just-tested populated database (296 transactions), with 64 warm-up transfers and setup funding excluded. Eight measured batches: 2,048 calls, 1,792 successful responses, 256 expected insufficient-funds rejections, 510 successful replay responses, 1,282 unique commits and 1,282 corresponding pending events. All per-run expected balance, key, receipt, reserve and event checks passed; zero discrepancies in independent reconciliation after every batch. 512 untimed hot-source replays validated the durable outcomes. Ending transaction count 1,666 before the runtime-role smoke: 296 starting + 64 warm-up + 24 setup funding + 1,282 measured commits.

| Trial | Workload | Workers | Calls/s | Unique commits/s | P50 ms | P95 ms | P99 ms |
|---:|---|---:|---:|---:|---:|---:|---:|
| 1 | disjoint | 1 | 81.42 | 81.42 | 10.64 | 23.58 | 34.86 |
| 1 | disjoint | 4 | 103.46 | 103.46 | 22.17 | 113.12 | 178.99 |
| 1 | hot-source | 4 | 210.12 | 105.06 | 13.31 | 47.95 | 65.80 |
| 1 | identical-key | 4 | 1273.91 | 4.98 | 1.67 | 6.94 | 22.49 |
| 2 | disjoint | 1 | 93.05 | 93.05 | 8.26 | 22.83 | 41.65 |
| 2 | disjoint | 4 | 180.99 | 180.99 | 18.54 | 38.18 | 60.11 |
| 2 | hot-source | 4 | 93.19 | 46.59 | 32.66 | 103.58 | 177.19 |
| 2 | identical-key | 4 | 468.20 | 1.83 | 4.77 | 30.13 | 39.79 |

Read [raw measured JSON](evidence/phase6-benchmark.json) and [benchmark methodology](BENCHMARK.md). These are observed service-call rates on this environment, not authenticated HTTP or production TPS, and the variation between trials must be retained. No wall-clock assertion or external broker delivery rate. [Security review](SECURITY_REVIEW.md) documents local guarantees and remaining public-deployment controls. No new runtime code, dependency, migration or CI configuration. At initial sandbox evaluation, owner normal-release compilation, Windows benchmark measurements and hosted CI were pending; the later acceptance evidence supersedes that status.
Windows verification passed on 2026-12-21: 43 unit tests, 174 PostgreSQL integration tests, and all eight benchmark batches. Raw results: evidence/phase6-windows-benchmark.json. Hosted CI #23/#24 subsequently passed.

## Phase 7 — native deployment and release verification (2026-12-21)

Phase 6 accepted: Windows 43 unit and 174 PostgreSQL integration tests, no failures/errors/skips (3:38); all eight benchmark batches passed (2:46 build), raw Windows evidence retained. Owner CI #23/#24 green at e815b09; remote main and peeled tag matched. Phase 7 is a local release candidate (0.1.0).

Sandbox Java 21.0.13.1, native PostgreSQL 17.6, Maven 3.9.11 offline, fresh non-superuser-owned test database. The sandbox JDK lacks ct.sym, so the compiler uses source/target 21 fallback. Final `clean verify`: 43 Surefire + 174 Failsafe, 0 failures/errors/skips, BUILD SUCCESS (1:15). Node frontend model: 4/4. An initial regression attempt produced 174 context errors due to a sandbox-stopped DB process; reran in one managed process session with fresh data and all passed. No code workaround or disabled test.

Separate fresh demo database: native bootstrap SQL, exact packaged 0.1.0 JAR migration launcher applied V1–V7, installed the existing grants and refused the wrong DB. Actual runtime privilege checks and projection-write denial passed. The HTTP smoke logic ran natively under the restricted role: anonymous/cross-owner denial, funding 100000, transfer 25000, replay, exact balances, balanced journal, full compensating reversal, three delivered events and zero independent discrepancies. After PostgreSQL and app process restart, migration revalidation/grants completed; all three receipts matched and final balances and counts remained correct. The secret generator refused overwrite, created three distinct secrets and used mode 0600 on Unix. YAML parsing and Python syntax checks passed.

Docker is unavailable in this sandbox. The psql bootstrap wrapper, container image build, Compose health/startup gates and network/UID behavior were pending at initial native verification; subsequent hosted workflow success is recorded below. The native test used JDBC and native restart adapters, not Docker. No public hosting, backup restore verification or vulnerability audit claimed. See [raw verification summary](evidence/phase7-verification.txt) and [deployment guide](DEPLOYMENT.md).

## Final Phase 7 acceptance — 2026-12-21

Owner Windows `mvnw.cmd -Ppostgres-it clean verify` compiled normal Java 21 target: Surefire 43 and Failsafe 174, no failures/errors/skips, BUILD SUCCESS (6:11). Packaged `target/ledgercore-0.1.0.jar`: 32,226,481 bytes. Git diff whitespace check returned no output. Existing outbox recovery test logged a delivery warning without any failure; test suite passed.

Remote main and peeled phase-7 tag verified at `a99334b0ad5371982cb338ebf9db2d71ac0a99ec` on 2026-12-21. Owner GitHub Actions screenshot: workflow #25 main green (1:11), #26 phase-7 green (1:12). The committed workflow has unconditional regression/frontend and Compose deployment smoke jobs. Aggregate success is observed in the screenshot; individual job logs were not separately retrieved. Native evidence, including migration guard, restricted-role permissions, three deliveries and persisted replay through PostgreSQL/app restart, is independently recorded above.

Development scope accepted/frozen. Finalization is documentation-only; no source, dependency, build, CI or migration change. Fresh CI for the final documentation commit and v0.1.0 tag remains a publication gate. No production capacity, external broker, public hosting, restore exercise or security audit claimed.

## Post-tag presentation update (2026-12-21)

The final documentation commit and peeled v0.1.0 tag matched remotely at 231c39d. Final commit/tag CI and the GitHub Release page were not independently inspected. The README now shows four owner-supplied Phase 5 screenshots (accounts, journal, reconciliation, events), cropped to the dashboard area with decoded pixels preserved, plus an architecture overview. No credentials or replay keys are included in the selected images. No application, migration, dependency or CI changes; prior test evidence is unchanged and no new runtime regression result is claimed. Video and public hosting remain deferred.
