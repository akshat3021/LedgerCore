# Gated roadmap

## Minimum credible portfolio release
Account ownership, controlled funding, immutable balanced double-entry transactions, real PostgreSQL atomic transfers, deterministic errors, safe locking and durable idempotency, compensating reversals, independent reconciliation, appropriately secured local demonstration, actual documented tests and benchmark, professional dashboard for core operations. Outbox/metrics are included in Phase 4 as lightweight components and should remain simple. No real money, FX, distributed services or consumer banking UI. Do not call the foundation a flagship release.

| Phase | Gate / deliverables |
|---|---|
| 0 Foundation | Toolchain pinned; migration applies; build/tests evidenced; safe no-mutation shell; invariants and schema documented; local setup + CI + state |
| 1A Ledger schema | V2 sealed funding schema, database projections, reserve, immutable posted data, invalid-commit and rollback tests; Windows and CI verified at ac87d20 |
| 1B Account/funding service | Explicit Spring JDBC account creation and simulated funding orchestration; service-level validation and tests, no public mutations; Windows and CI verified at ea5f685 |
| 2A Atomic transfers | V3, one locked seal path, transfer service, rollback and competing-spend tests; Windows and CI verified at f97e3cf |
| 2B Idempotency | V4 durable scoped keys, replay/conflict and rejection semantics; no public mutation exposure; Windows and CI verified at bce8ea4 |
| 3A Reversals | V5 exact compensating journal, durable keyed replay and unique original link; Windows and CI verified at d5247c5 |
| 3B Reliability | Independent read-only reconciliation; 100-request competing spend and replay workloads, real lock-timeout classification, no silent repairs; Windows and CI verified at 81cef7b |
| 4A Security/API | Authenticated ownership, disjoint admin role and versioned local API; main/tag CI verified at fb55e17 |
| 4B Events/observability | Transactional outbox, recovery and actual telemetry; Windows and main/tag CI verified at cc7ca4f; public demo deferred |
| 5 Dashboard | Actual data, journal inspector, safe simulated transfer/replay and concurrency controls, reconciliation/outbox/metrics; Windows desktop and main/tag CI verified at 4c6d6a8 |
| 6 Verification | All A-H verified on PostgreSQL; security review; measured reproducible service-call workloads with invariants; Windows and main/tag CI verified at e815b09; no fabricated metrics |
| 7 Release | Local Compose, restricted runtime, restart smoke, 0.1.0 accepted at a99334b (Windows and main/tag CI); v0.1.0 tag verified at 231c39d; final CI/release page not independently inspected; public hosting deferred |
| 8 Career | Honest resume bullets, architecture walkthrough and technical interview preparation |

Development phases 0–7 are accepted (12 checkpoints). Freeze new features for v0.1.0. Phase 8 is career preparation, not a new implementation phase. No phase advances automatically. Public hosting is a separate future decision.

## Learning checkpoint
Explain why debit is not synonymous with decrease, why transfers conserve total user claims, why BIGINT + bounds are safer than floating-point, why a CHECK cannot validate sum across rows, and why database locking is required across app instances. Exercise: derive the debit/credit postings for funding 10,000 and transferring 2,500; calculate expected reserve and user balances; identify which checks must be deferred to commit.
