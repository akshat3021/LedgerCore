# LedgerCore 0.1.0 release gate

This is a local simulator source release, not a public financial service. Phase 7 implementation accepted at `a99334b`; publication of v0.1.0 is a separate final checkpoint.

## Checklist
- [x] Windows Java 21-target Maven full PostgreSQL regression passes with zero failures/errors/skips (217/217).
- [x] Native packaged smoke and owner dashboard demonstration; hosted Phase 7 workflow #25/#26 green with regression/frontend and Docker jobs configured.
- [x] Owner approved finalizing v0.1.0 on 2026-12-21.
- [x] Final documentation commit present remotely at 231c39d.
- [ ] Independently confirm final commit/tag CI (not inspected).
- [x] Annotated v0.1.0 tag verified remotely, peeling to 231c39d on 2026-12-21.
- [ ] Publish GitHub source release using [release notes](RELEASE_NOTES.md); no signed binaries or registry image publication claimed.

## Original publication commands (Windows CMD)

Historical instructions retained for reference. The tag already exists; do not rerun the tag creation or move it for the README refresh.

After applying the final documentation patch to a clean checkout at a99334b:

```cmd
git status
git diff --check
git add README.md PROJECT_STATE.md PROJECT_HANDOFF.md ROADMAP.md CHANGELOG.md docs/TEST_REPORT.md docs/RELEASE.md docs/RELEASE_NOTES.md docs/evidence/phase7-verification.txt
git diff --cached --check
git diff --cached --stat
git commit -m "docs: finalize LedgerCore v0.1.0 release and handoff"
git push origin main
```

Only after the new main workflow passes and the working tree is clean:

```cmd
git status
git log -1 --oneline
git tag -a v0.1.0 -m "LedgerCore v0.1.0 - verified local ledger simulator"
git push origin v0.1.0
```

Wait for tag CI, then create the release at https://github.com/akshat3021/LedgerCore/releases/new using the **existing** v0.1.0 tag and title **LedgerCore v0.1.0**. Paste the notes from docs/RELEASE_NOTES.md, choose the normal release (not pre-release), and publish. GitHub supplies source archives; do not upload credentials, local DB dumps or generated artifacts. Verify the release and remote tag afterward. Never move the phase-7 tag; it records the accepted implementation.

## Release highlights
- PostgreSQL-enforced balanced journals, atomic transfers, immutable compensating reversals and independent reconciliation.
- Durable scoped idempotency and database-local transactional outbox with bounded retries and leases.
- Authenticated USER/ADMIN dashboard with strict owner scope, no default credentials.
- Phase 6 measured two-trial service-call benchmarks and correctness evidence on Windows (217 Java regression tests and 2,048 timed requests; 1,282 unique writes). Raw data in [Windows benchmark evidence](evidence/phase6-windows-benchmark.json).
- Dedicated Compose database volume, one-shot owner migration, restricted API identity, loopback-only publishing and deployment smoke.

No production TPS, external delivery guarantee, public deployment, penetration-test, vulnerability-free or disaster-recovery claim. See [deployment](DEPLOYMENT.md) and [security review](SECURITY_REVIEW.md).
