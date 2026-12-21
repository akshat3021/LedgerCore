# LedgerCore — continuation instructions

Owner: Akshat Aswal | Repository: https://github.com/akshat3021/LedgerCore.git | Windows checkout: `F:\LedgerCore`

This file is the repository entry point for a new chat, account or coding agent. It supersedes dated external handoff snapshots only when paired with a newer verified checkout.

## Current checkpoint (2026-12-21)
- Phase 0 through Phase 7 development complete. Accepted implementation: `a99334b0ad5371982cb338ebf9db2d71ac0a99ec`, phase-7 tag; owner screenshot CI #25/#26 green, Windows 217/217 tests. Final documentation commit `231c39d7dd85ce5cd9e1ca257f618794e754a6ae` and peeled v0.1.0 tag matched remotely on 2026-12-21. Final commit/tag CI and GitHub Release page were not independently inspected.
- v0.1.0 publication: read [release guide](docs/RELEASE.md) and [release notes](docs/RELEASE_NOTES.md). Confirm final commit/tag CI and publication if not already done. Do not move v0.1.0 or historical phase tags; README screenshots and architecture overview are a post-tag documentation-only refresh. Demo recording deferred.
- Preserve original V1–V7 migrations, local-only simulator boundary, explicit JDBC/transaction invariants, and all benchmark qualifications. Do not expand to real money or public hosting as part of maintenance.
- Next task after release: Phase 8 career preparation (architecture walkthrough, honest resume bullets and interviews). No additional features are scheduled.

## Read first
- [AGENTS.md](AGENTS.md): engineering and phase approval rules.
- [PROJECT_STATE.md](PROJECT_STATE.md): exact accepted baseline, current phase, verification gate, pending work.
- [ARCHITECTURE.md](ARCHITECTURE.md), [accounting model](docs/ACCOUNTING_MODEL.md), [transaction guarantees](docs/TRANSACTION_GUARANTEES.md): design and invariants.
- [API](docs/API.md), [database roles](docs/DATABASE_ROLES.md): implemented internal/HTTP contracts and permission boundaries. Read [local credentials](docs/AUTHENTICATION.md) and [outbox](docs/OUTBOX.md) before any demo; follow [dashboard guide](docs/DASHBOARD.md) for browser workflows.
- [Benchmark guide](docs/BENCHMARK.md), [security review](docs/SECURITY_REVIEW.md), [Test report](docs/TEST_REPORT.md), [roadmap](ROADMAP.md), [changelog](CHANGELOG.md): actual evidence and plans.

- [Deployment](docs/DEPLOYMENT.md), [release gate](docs/RELEASE.md): optional Compose, restricted runtime, restart verification, release limitations.

## Working agreement
LedgerCore demonstrates backend and relational database engineering, not real banking. Keep Java/Spring JDBC explicit and maintainable; do not add unnecessary frameworks, abstractions, public API or features beyond the approved phase. Never modify already-shared Flyway migrations. No credentials, generated builds, or database dumps in Git. No automatic commit/push/deployment or advancing phases. Report exact results and explain design decisions for technical interviews.

Confirm git status, HEAD/tag and owner Windows/CI evidence before assuming the current implementation is accepted. Keep the tracked state/test reports updated on acceptance. In a new chat ask the assistant first to read these files, summarize the verified checkpoint and outstanding gate, then wait for approval. A source ZIP has no Git history; use a clone plus the phase-specific patch for existing checkouts.

## Local verification
Java release 21 (owner JDK 25.0.1, CI 21), Maven wrapper 3.9.11, PostgreSQL 17, dedicated disposable `ledgercore_test`. Run from the checkout root. In Windows CMD:

```cmd
cd /d F:\LedgerCore
git status
git log -1 --oneline
set LEDGER_DB_URL
set LEDGER_DB_USER
if defined LEDGER_DB_PASSWORD (echo Password configured) else (echo Password missing)
mvnw.cmd -Ppostgres-it clean verify
```

Configure missing database values in the same shell using existing local credentials; never print or share the password. The integration guard checks the database name. Existing tests commit bounded simulated history and some owner-only corruption tests are rollback-only. Never target shared or production data. See the latest test report for expected counts. If a patch already applied, do not apply it again or reset the repository. Review staged files before committing and verify GitHub Actions for the exact committed checkpoint.
