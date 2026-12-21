# Phase 6 security verification and release constraints

Scope: source inspection of the local simulator's authenticated API, UI and database role definitions, plus regression tests against PostgreSQL. Not a penetration test, third-party vulnerability scan, or production audit. No network exposure is approved by this review.

| Boundary | Implementation / regression evidence | Residual constraint |
|---|---|---|
| Authentication | BearerAuthenticationFilter checks one exact bearer header, hashes the token and queries current enabled identity. SecureApiPostgresIT checks missing, invalid, duplicate, rotated and disabled credentials. | Provision/rotation/disable remain operator-managed; already-authorized requests may finish. |
| Role separation | ApiSecurityConfiguration enumerates exact role/method paths; denied by default. User/admin negative route tests and owner/participant tests use real HTTP. | Admin funding and reversal are trusted operator actions, not public flows. |
| Object authorization | Owner checks before transfer claim/replay, server-derived actor/owner, owner and participant read scope. Tests reject cross-owner reads and writes. | Recipient existence can be inferred; runtime DB role is not row-level user isolation. |
| Input and replay | Strict JSON integer minor units, validated UUIDs, stable errors, canonical scoped idempotency, rollback on infrastructure failure. | No global payload-size gate, per-user quota, automated rate limit or expired-key policy. |
| Web console | Four public static assets only, restrictive CSP, header-only credentials, DOM text rendering, no browser storage or third-party scripts. Tests check assets/identity/denied paths. | No public browser login, no remote TLS policy; browser isolation/mobile coverage incomplete. |
| Database | SQL grants and runtime-role smoke check immutable history, projections, credential administration and outbox privileges; non-superuser runtime. | Migration owner can bypass guards; protect owner and runtime credentials, backup and restore separately. |
| Operational monitoring | Admin-only metrics and bounded event list; local consumer deduplicates receipt, fences expired lease and bounds retries. | No external exactly-once or order guarantee, public redrive, ongoing alerting or retention. |

Phase 5 desktop owner demo verified USER and ADMIN connection; two accounts belonging to one user; funding, transfers and concurrent replay; balanced journal; compensating reversal; reconciliation and all three local receipts. Cross-owner and disabled-token cases are covered by real HTTP integration tests, not that desktop walkthrough. Fresh schema verification and runtime role smoke are recorded separately.

Before any non-loopback deployment, define a bounded demo data model, secure credential distribution and TLS termination; apply network/DB least privilege, request-size/rate limits, secret redaction, backups, abuse and load testing, dependency/SBOM review, and an explicit operational policy. Do not enable anonymous funding or embed an administrator token in a public frontend. No real payment, PII or banking data.

Phase 7 adds loopback-only container publishing, a private DB port, distinct generated credentials, non-root/read-only app, and startup gating on the dedicated migration process. The Docker daemon and host administrator remain trusted. This does not satisfy the public exposure checklist above; no public service or vulnerability scan is claimed.
