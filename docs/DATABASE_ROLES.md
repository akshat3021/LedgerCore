# Database privilege boundaries

Phase 1A–4B ordinary local development and CI use a dedicated database owner so Flyway can migrate. The authenticated Phase 4A API is local only. A database owner/superuser can alter or disable triggers, drop tables, or change grants; LedgerCore is not tamper-proof against that identity.

Before a public deployment, provision two distinct non-superuser identities: a migration/schema owner with schema creation/migration privileges and a fresh runtime role without ownership, role memberships, DDL, or administrative privileges. Do not use the database owner for HTTP requests. A DB administrator should create the role (use a secure password prompt rather than a literal password):
```sql
CREATE ROLE ledgercore_runtime LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOINHERIT;
```
In psql: `\password ledgercore_runtime`. Verify the database CONNECT policy and remove any unnecessary inherited/public grants in the dedicated database. Run [runtime-grants.sql](sql/runtime-grants.sql) as the schema owner after V7. It assumes a newly created role with no prior grants, the default public schema, and no untrusted schema creators. Never use it in a shared database.

The trusted runtime may read all ledger records and insert the narrowly specified account, transaction, draft and posting columns, then update only journal.state. For V4 it may insert the four claim identity/fingerprint columns and update only status, transaction_id, rejection_code; trigger-generated times, identity and terminal state cannot be changed. There are no delete or truncate grants for keys. The Phase 4A HTTP layer enforces authenticated user/owner/admin access; a DB service identity is not an end-user authorization boundary. The runtime cannot directly update projections, change ledger history, truncate, delete, alter schema or write Flyway history. Four narrowly scoped SECURITY DEFINER trigger functions owned by the migration identity use fixed pg_catalog search paths and qualified tables to initialize balances, lock/validate entries and apply projections for FUND/TRANSFER/REVERSAL. Their public execute privilege is revoked. Do not grant schema CREATE to runtime or execute of new privileged functions without review.

The depth check on projection writes is only defense against accidental direct DML by the development owner. It is not a permission boundary. Privilege isolation and trusted migration-owned trigger definitions are essential.

When using separate identities, run migrations with the migration role in a controlled step, then start the application with the runtime credentials and `SPRING_FLYWAY_ENABLED=false`. Verify ordinary role permissions with a database administration smoke test. The development profile is unchanged; do not switch to these deployment credentials for the standard Flyway integration suite. Public deployment still requires a release security review and deployment-specific privilege and access checks.

Optional repeatable privilege smoke: on a disposable database named `ledgercore_test` owned by the migration identity, create the fresh runtime role, apply the grants as owner and execute [runtime-role-smoke.sql](sql/runtime-role-smoke.sql) connected as that runtime role. It commits one simulated funding operation and checks eighteen privilege denials (the twelve earlier denials plus six outbox event/receipt restrictions). It refuses execution in any other database or role. It is intentionally not part of the standard suite, which must work without permission to create roles.

Phase 1B additionally ran all 24 service integration cases as the restricted runtime role after migration, with Flyway disabled and the disposable test database fully prepared. See TEST_REPORT.md. Those earlier service tests did not authenticate HTTP callers.

Phase 2A repeated all 48 account/funding and transfer service integration cases as the restricted runtime role after V3, including the observed lock wait and rejected direct transfer writes. The five privilege denials also passed. See TEST_REPORT.md.

Phase 2B repeated all 66 keyed, transfer and account/funding service tests as the restricted runtime role on V4; eight permission denials and cross-JVM receipt replay passed. See TEST_REPORT.md.

Phase 3A repeated all 88 account/funding, transfer, keyed and reversal service tests on V5 under the restricted runtime role, including raw SQL invalid reversals, original-link contention, cross-JVM replay and nine permission denials. See TEST_REPORT.md.

Phase 3B uses the existing V5 runtime grants. On-demand reconciliation requires only existing SELECT access. Final restricted-runtime repeat passed three reliability and three non-corruption reconciliation cases; the initial 12-worker pool-acquisition timeout and the four-worker harness revision are documented in TEST_REPORT.md. Owner-only rollback corruption cases are not run with the runtime identity.

Phase 4A adds SELECT on api_principal; provisioning, rotation and disabling require the migration owner. Runtime must not receive INSERT, UPDATE or DELETE there. Legacy ledger actor/owner UUIDs deliberately have no foreign key to V6 so historical internal calls remain valid. The HTTP boundary resolves new identities, not the database ledger schema. See AUTHENTICATION.md.

Phase 4B: V7 adds the fifth SECURITY DEFINER trigger for enqueue (fixed search path, qualified table, revoked PUBLIC execute). Runtime has SELECT on events/receipts, UPDATE only queue-state columns, and INSERT only receipt event_id. It cannot insert events, edit immutable event facts or receipt timestamps, delete/truncate event history. Reapply runtime-grants.sql after migration. This trusted role can change queue state; do not expose SQL credentials to users.

Phase 7 packages this separation for a dedicated `ledgercore_demo` Compose volume. The bootstrap creates both non-superuser roles, the one-shot migrator applies V1–V7 and existing grants, and the app has only runtime credentials. The deployment smoke checks the actual runtime role and direct projection-write denial; public hosting remains out of scope. See [deployment](DEPLOYMENT.md).
