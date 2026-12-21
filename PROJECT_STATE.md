# LedgerCore — project state

Owner: Akshat Aswal | Checkpoint date: 2026-12-21 | Version: 0.1.0 (release candidate)

## Current phase
**PHASE_7_AWAITING_OWNER_VERIFICATION.** Phase 6 accepted at `e815b0906daf08dc06129458ae00d31ef81dbe88` (remote main and peeled phase-6 tag matched; owner screenshot CI #23/#24 green, 52s each). Windows JDK 25 compiled to Java 21, 43 unit + 174 PostgreSQL integration tests passed, no failures/errors/skips (3:38); 8 benchmark batches, 2,048 calls, 1,282 commits/events, 510 successful replays, 256 expected rejections and zero discrepancies (2:46 build). Raw Windows benchmark saved in docs/evidence. Phase 5 previously accepted at 4c6d6a8 with desktop USER/ADMIN walkthrough. No public deployment approved.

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
- [x] Owner Windows benchmark and hosted CI passed at e815b09.

## Decisions and limitations
Local simulator only, no real money or public deployment. No public login/registration, cookies, Basic auth, automated expiry or credential-management UI. Local dashboard accepts only manually provisioned tokens. Operator provisions/rotates/disables through migration role. Revocation checked per request, not cancellation of in-flight writes. Source ownership checked before idempotency, and immutable account ownership makes this safe across the service call. Participants see account identifiers and posted facts, not foreign balances/owners. Recipient existence may be inferred through transfer attempts. SQL role is not end-user row-level security. Owner can bypass DB guards. No rate limiting, quotas or payload-size gate; remote TLS and deployment review pending. Account creation is non-idempotent. Keyed financial replay returns same committed status/body; no automatic retries. Reconciliation is on-demand with full scans, no persistence, scheduler or automatic repair. Outbox is a database-local receipt simulator, worker off by default, attempts capped at five, terminal DEAD retained, no external broker, automatic redrive, retention or external exactly-once/ordering claim. Queue counts durable, worker metrics JVM-local. Measured service-call workloads are not HTTP or production capacity claims. Sandbox JDK lacks ct.sym; sandbox uses compiler source/target fallback. Phase 6 owner/CI normal release compile passed; Phase 7 normal compile pending.

## Phase 7 gate
- [x] Version 0.1.0 release candidate, optional local Compose deployment, dedicated persistent demo DB, migration/runtime separation and non-root app, CI deployment smoke definition.
- [x] Native 217/217 Java regression (1:15), 4/4 frontend; packaged 0.1.0 native migration/role guard, three financial commits and deliveries, independent reconciliation and replay across DB/app restart passed. See docs/evidence/phase7-verification.txt.
- [ ] Owner normal release build and hosted container smoke; Docker engine unavailable in sandbox.
- [ ] Review, checkpoint and owner approval of version tag/release. No external hosting or publication.

## Next proposed task (not started)
After Phase 7 acceptance and release approval: Phase 8 career preparation (resume, system design walkthrough, interview exercises). Public hosting is separate and requires explicit scope/security approval.
