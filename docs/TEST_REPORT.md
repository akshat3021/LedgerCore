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
