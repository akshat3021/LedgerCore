# LedgerCore — project state

Owner: Akshat Aswal | Checkpoint date: 2026-12-21 | Version: 0.1.0-SNAPSHOT

## Current phase
**PHASE_4A_AWAITING_OWNER_VERIFICATION.** Phase 3B accepted: owner's Windows verification showed 129 PostgreSQL integration cases, no failures/errors/skips, BUILD SUCCESS (2:21). GitHub Actions #15 (main) and #16 (phase-3b) green at `81cef7bab20767c1cdffa4873c0a2f8fab60c277`. Phase 4A is based on that exact main/tag; no Phase 4A commit/push performed.

## Implemented
- Java 21 release target (build JDK 21–25), Spring Boot 3.5.16, Maven 3.9.11, PostgreSQL 17. V1–V5 and the existing ledger write path, Maven and CI unchanged.
- Account creation, sealed simulated FUND, TRANSFER and full compensating REVERSAL with DB-managed projections, UUID-ordered locks, immutable posted history and deferred commit validation.
- V4/V5 durable idempotency: actor/operation/key scope, canonical SHA-256 fingerprint, immutable terminal success/rejection, sealed transaction link and deferred pending-claim guard; nested savepoint, unexpected failures roll back claims.
- Independent read-only repeatable-read reconciliation using posted entries, projection/ledger disagreement, reserve/claims, journal/transaction templates, reversal and idempotency links.
- 100-request correctness workloads; four workers, pool four. Real lock timeout rollback/retry.
- Phase 4A: V6 principal identities, manually provisioned 256-bit opaque bearer tokens (digest stored only), disjoint USER/ADMIN roles, fail-closed method allowlist, actor/owner from authentication. Account create/read/history, participant transaction/journal inspection, owner transfer, admin funding/reversal/reconciliation. Strict JSON minor units and names, stable errors, bounded UUID-cursor pages. No financial write without authentication.

## Phase 4A gate
- [x] Authentication, owner and role boundaries, explicit API DTOs, reuse existing keyed writers.
- [x] V5 populated upgrade initial 190/190 (40 unit + 150 integration); final fresh V1–V6 193/193 (40 unit + 153 integration, including 24 new HTTP/security cases), zero failures/errors/skips.
- [x] Restricted runtime: twelve privilege denials, credential SELECT, independent balance check and 15-request HTTP smoke.
- [ ] Owner Windows and hosted CI, then commit/tag checkpoint.

## Decisions and limitations
Local simulator only, no real money or public deployment. No public login/registration, cookies, Basic auth, automated expiry or credential UI. Operator provisions/rotates/disables through migration role. Revocation checked per request, not cancellation of in-flight writes. Source ownership checked before idempotency, and immutable account ownership makes this safe across the service call. Participants see account identifiers and posted facts, not foreign balances/owners. Recipient existence may be inferred through transfer attempts. SQL role is not end-user row-level security. Owner can bypass DB guards. No rate limiting, quotas or payload-size gate; remote TLS and deployment review pending. Account creation is non-idempotent. Keyed financial replay returns same committed status/body; no automatic retries. Reconciliation is on-demand with full scans, no persistence, scheduler or automatic repair. No throughput claim. Sandbox JDK lacks ct.sym; compiler source/target fallback, normal release build pending owner/CI.

## Next proposed task (not started)
Phase 4B: transactional outbox/recovery and actual operational telemetry. Agree on scope and failure semantics before implementation. No automatic phase advance.
