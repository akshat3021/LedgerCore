# LedgerCore — project state

Owner: Akshat Aswal | Checkpoint date: 2026-12-21 | Version: 0.1.0 (tagged)

## Current phase
**PHASE_7_ACCEPTED / V0.1.0_TAG_VERIFIED.** Development scope through Phase 7 is complete and frozen. Owner Windows normal Java 21-target build: 43 unit + 174 PostgreSQL integration tests, no failures/errors/skips (6:11); JAR 0.1.0, 32,226,481 bytes. Phase 7 checkpoint `a99334b0ad5371982cb338ebf9db2d71ac0a99ec`: remote main and peeled phase-7 tag matched on 2026-12-21; owner screenshot CI #25 (main, 1:11) and #26 (phase-7, 1:12) green. The committed workflow contains unconditional regression/frontend and Docker deployment jobs; individual hosted logs were not independently inspected. Phase 6 accepted at e815b09; 2,048 timed calls, 1,282 distinct commits/events, 510 matching replays, 256 expected rejections and zero discrepancies. Raw Windows evidence retained. Phase 5 accepted at 4c6d6a8 with USER/ADMIN desktop walkthrough. The owner approved preparing v0.1.0 on 2026-12-21; The final documentation commit `231c39d7dd85ce5cd9e1ca257f618794e754a6ae` and peeled v0.1.0 tag matched remotely on 2026-12-21. Final commit/tag CI and the published GitHub Release page were not independently inspected. No public deployment approved.

## Implemented
- Java 21 release target (build JDK 21–25), Spring Boot 3.5.16, Maven 3.9.11, PostgreSQL 17. V1–V7 and the existing Java ledger write path unchanged; Phase 7 added optional deployment launcher and CI deployment verification.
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
Local simulator only, no real money or public deployment. No public login/registration, cookies, Basic auth, automated expiry or credential-management UI. Local dashboard accepts only manually provisioned tokens. Operator provisions/rotates/disables through migration role. Revocation checked per request, not cancellation of in-flight writes. Source ownership checked before idempotency, and immutable account ownership makes this safe across the service call. Participants see account identifiers and posted facts, not foreign balances/owners. Recipient existence may be inferred through transfer attempts. SQL role is not end-user row-level security. Owner can bypass DB guards. No rate limiting, quotas or payload-size gate; remote TLS and deployment review pending. Account creation is non-idempotent. Keyed financial replay returns same committed status/body; no automatic retries. Reconciliation is on-demand with full scans, no persistence, scheduler or automatic repair. Outbox is a database-local receipt simulator, worker off by default in native development (on in Compose), attempts capped at five, terminal DEAD retained, no external broker, automatic redrive, retention or external exactly-once/ordering claim. Queue counts durable, worker metrics JVM-local. Measured service-call workloads are not HTTP or production capacity claims. Sandbox JDK lacks ct.sym; sandbox uses compiler source/target fallback. Phase 6 and Phase 7 owner normal release compile passed.

## Phase 7 gate
- [x] Version 0.1.0 release candidate, optional local Compose deployment, dedicated persistent demo DB, migration/runtime separation and non-root app, CI deployment smoke definition.
- [x] Native 217/217 Java regression (1:15), 4/4 frontend; packaged 0.1.0 native migration/role guard, three financial commits and deliveries, independent reconciliation and replay across DB/app restart passed. See docs/evidence/phase7-verification.txt.
- [x] Owner normal release build and hosted CI #25/#26 green at a99334b; Docker engine unavailable in sandbox, native smoke verified separately.
- [x] Phase 7 checkpoint verified; owner approved finalizing v0.1.0.
- [x] Final documentation committed and v0.1.0 tag verified remotely at 231c39d.
- [ ] Confirm final commit/tag CI and GitHub Release publication if not already done. No external hosting or container registry publication.

## Next proposed task (not started)
Presentation-only README refresh uses cropped owner Phase 5 screenshots and an architecture overview; no changes to released code or tag. Demo recording deferred by owner. After release publication: Phase 8 career preparation (resume, system design walkthrough, interview exercises). Public hosting is separate and requires explicit scope/security approval.
