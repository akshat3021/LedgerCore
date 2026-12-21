# LedgerCore — project state

Owner: Akshat Aswal | Checkpoint date: 2026-12-21 | Version: 0.1.0-SNAPSHOT

## Current phase
**PHASE_4B_AWAITING_OWNER_VERIFICATION.** Phase 4A accepted via owner's GitHub Actions screenshot: #17 (main) and #18 (phase-4a) green at `fb55e176ffe72e651f852d84c0f2de4f7a4123cb`; verified matching remote main/tag. Separate Windows Phase 4A test log not supplied in this chat. Phase 4B is based on this exact checkpoint; no Phase 4B commit/push performed.

## Implemented
- Java 21 release target (build JDK 21–25), Spring Boot 3.5.16, Maven 3.9.11, PostgreSQL 17. V1–V6 and the existing Java ledger write path, Maven and CI unchanged.
- Account creation, sealed simulated FUND, TRANSFER and full compensating REVERSAL with DB-managed projections, UUID-ordered locks, immutable posted history and deferred commit validation.
- V4/V5 durable idempotency: actor/operation/key scope, canonical SHA-256 fingerprint, immutable terminal success/rejection, sealed transaction link and deferred pending-claim guard; nested savepoint, unexpected failures roll back claims.
- Independent read-only repeatable-read reconciliation using posted entries, projection/ledger disagreement, reserve/claims, journal/transaction templates, reversal and idempotency links.
- 100-request correctness workloads; four workers, pool four. Real lock timeout rollback/retry.
- Phase 4A: V6 principal identities, manually provisioned 256-bit opaque bearer tokens (digest stored only), disjoint USER/ADMIN roles, fail-closed method allowlist, actor/owner from authentication. Account create/read/history, participant transaction/journal inspection, owner transfer, admin funding/reversal/reconciliation. Strict JSON minor units and names, stable errors, bounded UUID-cursor pages. No financial write without authentication.
- Phase 4B: V7 journal-seal trigger and backfill, one event per posted financial transaction, stable transaction UUID, local receipt/dedup, lease fencing, 5-attempt cap and backoff. Opt-in scheduled worker and admin read-only event list/actual telemetry.

## Phase 4B gate
- [x] Atomic enqueue/backfill, rollback/replay, SKIP LOCKED claims, stale lease fencing, bounded retry/terminal recovery, local consumer dedup, admin telemetry.
- [x] Populated V6 upgrade: 212/212 (40 unit + 172 integration), zero failures/errors/skips.
- [x] Final fresh V1–V7: 212/212 (40 unit + 172 integration), zero failures/errors/skips.
- [x] Distinct runtime role: 18 privilege denials, scheduled-worker process restart recovered one durable receipt without another funding or balance change.
- [ ] Owner Windows and hosted CI, then commit/tag checkpoint.

## Decisions and limitations
Local simulator only, no real money or public deployment. No public login/registration, cookies, Basic auth, automated expiry or credential UI. Operator provisions/rotates/disables through migration role. Revocation checked per request, not cancellation of in-flight writes. Source ownership checked before idempotency, and immutable account ownership makes this safe across the service call. Participants see account identifiers and posted facts, not foreign balances/owners. Recipient existence may be inferred through transfer attempts. SQL role is not end-user row-level security. Owner can bypass DB guards. No rate limiting, quotas or payload-size gate; remote TLS and deployment review pending. Account creation is non-idempotent. Keyed financial replay returns same committed status/body; no automatic retries. Reconciliation is on-demand with full scans, no persistence, scheduler or automatic repair. Outbox is a database-local receipt simulator, worker off by default, attempts capped at five, terminal DEAD retained, no external broker, automatic redrive, retention or external exactly-once/ordering claim. Queue counts durable, worker metrics JVM-local. No throughput claim. Sandbox JDK lacks ct.sym; compiler source/target fallback, normal release build pending owner/CI.

## Next proposed task (not started)
Phase 5: developer dashboard for authenticated account/transfer/reversal workflows, journal inspection, reconciliation, outbox and measured operational telemetry. Agree on dashboard scope before implementation. No automatic phase advance.
