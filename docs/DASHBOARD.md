# Local developer dashboard

Open http://127.0.0.1:8080/dashboard/index.html after starting LedgerCore with its dedicated local demo database:

```cmd
cd /d F:\LedgerCore
mvnw.cmd spring-boot:run
```

Set the existing LEDGER_DB_URL, LEDGER_DB_USER and LEDGER_DB_PASSWORD variables in this CMD first. Do not use the integration-test database for the demo. Set LEDGER_OUTBOX_ENABLED=true before startup to exercise the local scheduled consumer; otherwise events remain pending.

## Demonstration

1. Follow [AUTHENTICATION.md](AUTHENTICATION.md) to provision two distinct USER identities and one ADMIN; keep the tokens private. Connect by pasting one token into the local dashboard. No default credential exists.
2. Create one account under each USER identity. Copy the account UUIDs from the account detail. Disconnect between identities. Account creation is not idempotent; refresh your account list before attempting another creation if the outcome is unknown.
3. Connect as ADMIN, open Simulated funding, enter the first account UUID and 10000 paise (₹100). Submit once. Copy the key and keep the payload privately if you need to resume after closing or disconnecting.
4. Connect as the first USER. Inspect the funded account and choose Transfer from account. Enter the second UUID, 2500 paise (₹25) and keep the original key. Submit and inspect the actual receipt. Replay once or four times concurrently: each sends the exact captured payload and key, not four distinct transactions. Compare the returned transaction UUIDs and refresh account history/balances. A new operation uses a new key. An unconfirmed result must be retried with the same key and payload, never a replacement key.
5. Inspect the transfer journal as either participating USER. Debits and credits are integer paise, formatted as INR; the journal arithmetic check is not independent reconciliation.
6. Connect as ADMIN. Reverse the original transfer by UUID (if eligible); run reconciliation and inspect the actual queue counts, recent event records and process-local worker metrics. Refresh the monitor after delivery; worker counters reset after restart. No external broker, public operator controls or fabricated data.

## Boundaries

The static HTML, CSS and two JavaScript modules are served by Spring Boot from the exact public GET allowlist. They contain no account or financial data. GET /api/v1/session returns the authenticated principal UUID and role; no new credential or cookie is issued. All underlying endpoints enforce the same role and ownership checks as before. Browser navigation only limits the visible controls; server authorization is authoritative.

The token, forms and receipts live only in tab memory; disconnect, reload and page exit clear them. Disconnect aborts outstanding client fetches but does not revoke the token or guarantee cancellation of a server transaction. Do not store tokens in browser storage, URLs or logs. For a retry after reconnect, manually re-enter the same original payload and key. The UI is local only, not a public login page. No third-party scripts or fonts; the strict content security policy limits scripts, styles and API connections to the same origin. Remote TLS, deployment hardening, quotas and credential distribution remain separate work.

Account and journal reads are bounded, independent requests; the dashboard does not claim a multi-request consistent snapshot. Concurrent replay demonstrates one scoped key, not competing spends or throughput. Existing PostgreSQL correctness tests retain coverage for competing spends.

Optional dependency-free frontend unit checks (Node.js 20+): `node --test src/test/frontend/dashboard-model.test.mjs`. Node is not required to run or build LedgerCore.
