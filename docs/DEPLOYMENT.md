# Local release deployment

LedgerCore 0.1.0 is a simulated ledger, not a banking product. The Compose topology is a private, single-host demonstration with a dedicated persistent PostgreSQL 17 volume. It does not deploy to a hosting provider, expose a public API or contain pre-provisioned USER/ADMIN tokens.

## Topology and startup

```mermaid
flowchart LR
  B[Local browser] -->|127.0.0.1:8080| A[Non-root API + dashboard]
  M[One-shot Flyway migrator] -->|Owner credentials| D[(PostgreSQL demo volume)]
  A -->|Restricted runtime credentials| D
  M -. successful migration and grants .-> A
```

Postgres has no published host port. The database's initialization SQL creates distinct non-superuser migration and runtime identities and revokes PUBLIC connection, temporary-object and public-schema access. The one-shot Java launcher runs the existing Flyway migrations and the existing grants file as the migration owner, then exits. Compose gates API startup on successful completion. The long-running app receives only runtime credentials, does not run Flyway, runs as UID 10001, has a read-only root filesystem, drops capabilities and uses a writable temporary filesystem. Health checks expose only status. The local receipt worker is enabled in this deployment; it remains off by default for native development.

## Option A: Docker Compose (optional)

Requires Docker Engine/Desktop with modern Compose v2 supporting completed-service dependencies and `--wait`, Python 3, and sufficient memory/disk. Use a current Docker Engine (28 or newer) and local firewall; older releases can have loopback port exposure limitations. On a memory-constrained Windows laptop, use Option B instead, and let GitHub Actions verify the container path. No Docker required for the existing Maven/PostgreSQL workflow.

Run from repository root, in CMD:

```cmd
python deploy\create-env.py
docker compose --env-file .env.demo pull db
docker compose --env-file .env.demo build migrate
docker compose --env-file .env.demo up -d --no-build
docker compose --env-file .env.demo ps -a
curl.exe http://127.0.0.1:8080/actuator/health
```

The generator refuses overwrite and writes three distinct high-entropy secrets to ignored `.env.demo`. Keep it private and retain it with the volume. Environment variables in the invoking shell can override Compose file values; do not set conflicting DEMO_* values. Never share `docker compose config` output, environment dumps or Docker inspection output containing credentials. If port 8080 is occupied, edit DEMO_PORT in that file and use that port below. Do not change the bind to a public interface. The image is built locally using Java 21 and Maven 3.9.11; base image tags follow Java 21/PostgreSQL 17 update lines, not immutable digests. Builds are repeatable procedures, not byte-identical artifacts or a vulnerability audit.

Open http://127.0.0.1:8080/dashboard/index.html (adjust port if changed). To provision identities, follow the PowerShell generation instructions in [AUTHENTICATION.md](AUTHENTICATION.md), then execute the digest-only INSERT as the migration role in the dedicated container DB:

```cmd
docker compose --env-file .env.demo exec db sh
```

Inside that container shell:

```sh
PGPASSWORD="$DEMO_MIGRATOR_PASSWORD" psql -h 127.0.0.1 -U ledgercore_migrator -d ledgercore_demo
```

Paste the generated SQL digest only, then `\q` and `exit`. Never use the DB runtime or postgres administrator credential in the dashboard; it needs the separately generated bearer token. Follow [DASHBOARD.md](DASHBOARD.md) for the operator walkthrough.

### Automated deployment smoke

```cmd
python deploy\smoke.py
```

This creates three temporary principals, two user accounts, one funding, one transfer and one reversal. It verifies runtime privilege restrictions, unauthenticated and cross-owner denial, exact balances, balanced postings, reconciliation, three delivered events, both process/database restart and durable receipt replay. It reruns the migration process against the retained data. It does not delete ledger history; run only on the dedicated local demo. It interrupts the demo while testing restarts. GitHub Actions performs the same smoke on an isolated Compose project. It does not push images or deploy externally.

### Stop, restart and recover

```cmd
docker compose --env-file .env.demo down
docker compose --env-file .env.demo up -d --no-build
```

Normal down retains the named volume. **Do not use down -v** unless deliberately deleting all simulated demo records; CI uses it only on disposable runners. Changing the generated passwords does not update an initialized PostgreSQL volume; coordinate rotation inside PostgreSQL and update the secret file, or explicitly start a new disposable demo. Do not try to fix a migration error by disabling triggers, Flyway validation or deleting history. Inspect migration exit status/logs locally (do not paste secrets), stop app before upgrades, take a backup, rebuild, and rerun the migration process before starting app. Do not run different application versions against one demo volume concurrently.

For a logical backup on a stopped/quiesced demo app (CMD, from the repository root):

```cmd
docker compose --env-file .env.demo stop app
docker compose --env-file .env.demo exec -T db sh -c "pg_dump -U postgres -d ledgercore_demo --no-owner --no-acl" > ledgercore-demo-backup.sql
docker compose --env-file .env.demo start app
```

Store backups outside the repo and protect them as sensitive (credential digests included). Verify the dump exit status before restarting. A backup by itself is not proof of restorability; test restore into an isolated database with owner/grants re-established, never over the active volume. Automated backup/restore and disaster recovery are **not** verified by this release.

## Option B: native Windows (low memory)

The existing [README](../README.md) Maven + PostgreSQL instructions remain supported. Build with `mvnw.cmd clean package`; the versioned JAR is `target\ledgercore-0.1.0.jar`. Start it with `java -Xmx256m -jar target\ledgercore-0.1.0.jar` after setting the correct dedicated development DB credentials in the same CMD window. Use [database role instructions](DATABASE_ROLES.md) to run the native app under a distinct restricted role and disable Flyway after separately migrating. The standard development/test profile and database are not altered by Compose. Do not point the test suite at the demo.

## Release and public exposure boundary

The first release is a **local developer/demo release**. No public registration, public funding, embedded admin token, production SLA, real money, external broker, or public hosting. TLS termination, rate/payload limits, quotas, bounded demo tenancy, credential distribution/rotation, vulnerability review, restore exercises, and operational support must be separately designed and verified before internet exposure. Keep least-privilege DB grants even on local deployments. A trusted database administrator can still override trigger protections; do not market the system as tamper-proof.
