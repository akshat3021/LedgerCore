# LedgerCore — project state

Owner: Akshat Aswal | Checkpoint date: 2026-12-21 | Version: 0.1.0-SNAPSHOT

## Current phase
**PHASE_6_LOCALLY_VERIFIED_AWAITING_CI.** Phase 5 accepted on Windows (174 integration tests, zero failures, errors or skips, 6:13) and from desktop owner demonstration: exact funded and transferred balances, matching four-request replays, balanced journal, compensating reversal, three delivered events/receipts, reconciliation of three accounts and three transactions without discrepancies. GitHub Actions #21 (main) and #22 (phase-5) green at `4c6d6a8e687eb8324102c986f418727349d68950`; remote main and peeled tag verified using TLS. Phase 6 starts at that exact checkpoint; no commit/push performed.

## Implemented
- Java 21 release target (build JDK 21–25), Spring Boot 3.5.16, Maven 3.9.11, PostgreSQL 17. V1–V7 and the existing Java ledger write path, Maven and CI unchanged.
- Account creation, sealed simulated FUND, TRANSFER and full compensating REVERSAL with DB-managed projections, UUID-ordered locks, immutable posted history and deferred commit validation.
- V4/V5 durable idempotency: actor/operation/key scope, canonical SHA-256 fingerprint, immutable terminal success/rejection, sealed transaction link and deferred pending-claim guard; nested savepoint, unexpected failures roll back claims.
- Independent read-only repeatable-read reconciliation using posted entries, projection/ledger disagreement, reserve/claims, journal/transaction templates, reversal and idempotency links.
- 100-request correctness workloads; four workers, pool four. Real lock timeout rollback/retry.
- Phase 4A: V6 principal identities, manually provisioned 256-bit opaque bearer tokens (digest stored only), disjoint USER/ADMIN roles, fail-closed method allowlist, actor/owner from authentication. Account create/read/history, participant transaction/journal inspection, owner transfer, admin funding/reversal/reconciliation. Strict JSON minor units and names, stable errors, bounded UUID-cursor pages. No financial write without authentication.
- Phase 4B: V7 journal-seal trigger and backfill, one event per posted financial transaction, stable transaction UUID, local receipt/dedup, lease fencing, 5-attempt cap and backoff. Opt-in scheduled worker and admin read-only event list/actual telemetry.

- Phase 5: same-origin local browser console with USER account/history/journal/transfer and ADMIN funding/reversal/reconciliation/outbox. Exact immutable serialized replay, no browser credential persistence, strict CSP and verified identity endpoint.

## Phase 6 gate
- [x] Opt-in bounded PostgreSQL performance harness with accounting and outbox assertions; no runtime dependency or schema change.
- [x] Fresh V1–V7: 217/217 Java regression tests, 4 frontend tests; 8 benchmark batches (2,048 timed calls, 1,282 commits/events, 256 expected rejections, zero discrepancies); non-superuser runtime smoke and 18 privilege denials passed.
- [ ] Owner Windows benchmark and hosted CI; commit/tag only after review.

## Decisions and limitations
Local simulator only, no real money or public deployment. No public login/registration, cookies, Basic auth, automated expiry or credential-management UI. Local dashboard accepts only manually provisioned tokens. Operator provisions/rotates/disables through migration role. Revocation checked per request, not cancellation of in-flight writes. Source ownership checked before idempotency, and immutable account ownership makes this safe across the service call. Participants see account identifiers and posted facts, not foreign balances/owners. Recipient existence may be inferred through transfer attempts. SQL role is not end-user row-level security. Owner can bypass DB guards. No rate limiting, quotas or payload-size gate; remote TLS and deployment review pending. Account creation is non-idempotent. Keyed financial replay returns same committed status/body; no automatic retries. Reconciliation is on-demand with full scans, no persistence, scheduler or automatic repair. Outbox is a database-local receipt simulator, worker off by default, attempts capped at five, terminal DEAD retained, no external broker, automatic redrive, retention or external exactly-once/ordering claim. Queue counts durable, worker metrics JVM-local. Measured service-call workloads are not HTTP or production capacity claims. Sandbox JDK lacks ct.sym; compiler source/target fallback, normal release build pending owner/CI.

## Next proposed task (not started)
Phase 7: bounded local/demo deployment and release hardening, only after Phase 6 owner acceptance. No automatic phase advance.
