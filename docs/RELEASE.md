# LedgerCore 0.1.0 release gate

This is a local simulator release candidate, not a public financial service. Do not create or publish an official release until owner verification and both hosted CI checks succeed on the exact checkpoint.

## Checklist
- [ ] Windows Java 21-target Maven full PostgreSQL regression passes with zero failures/errors/skips.
- [ ] Native packaged demo/owner workflow or documented prior dashboard demonstration; Docker job builds, migrates, restricts runtime, and verifies restart on GitHub Actions.
- [ ] Phase 7 changes reviewed; no secrets, generated builds or backups staged.
- [ ] State, evidence and handoff reflect the accepted commit; main and phase-7 tag green.
- [ ] Owner explicitly approves version tag `v0.1.0` and optional GitHub Release (source release; no claimed signed binaries or container registry publication).

## Release highlights
- PostgreSQL-enforced balanced journals, atomic transfers, immutable compensating reversals and independent reconciliation.
- Durable scoped idempotency and database-local transactional outbox with bounded retries and leases.
- Authenticated USER/ADMIN dashboard with strict owner scope, no default credentials.
- Phase 6 measured two-trial service-call benchmarks and correctness evidence on Windows (217 Java regression tests and 2,048 timed requests; 1,282 unique writes). Raw data in [Windows benchmark evidence](evidence/phase6-windows-benchmark.json).
- Dedicated Compose database volume, one-shot owner migration, restricted API identity, loopback-only publishing and deployment smoke.

No production TPS, external delivery guarantee, public deployment, penetration-test, vulnerability-free or disaster-recovery claim. See [deployment](DEPLOYMENT.md) and [security review](SECURITY_REVIEW.md).
