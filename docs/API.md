# API

## Implemented HTTP (Phase 0–1B)
`GET /actuator/health`: responds 200 with {"status":"UP"} when the application is running and backing DB is healthy; details hidden. Other paths (including unknown paths) are denied by the security chain. No financial endpoints, login or administrative credential exists. V2 provides an internal database funding protocol, now called by Java services, not a public HTTP API. Do not publish this as a usable transaction engine.

## Internal application services (Phase 1B)
These are trusted Spring bean calls, **not network endpoints**.

| Method | Return / validation |
|---|---|
| AccountService.createUserAccount(UUID ownerId) | AccountSnapshot with zero normal balance; server-assigned account UUID; owner required |
| AccountService.getAccount(UUID accountId) | AccountSnapshot; AccountNotFoundException if missing; account ID required |
| AccountService.getSystemReserve(String currency) | Single system reserve AccountSnapshot, INR only |
| FundingService.fund(UUID destinationAccountId, UUID actorId, String currency, long amountMinor) | FundingReceipt containing committed/sealed journal and transaction IDs, amount, currency, actor, source/destination, timestamp; active user destination only |

Invalid arguments raise IllegalArgumentException; missing accounts raise AccountNotFoundException; unexpected invariant/database errors propagate. When participating in an outer transaction, receipts are provisional until its commit. There is no idempotency key or automatic retry yet. Do not accept client-supplied owner/actor IDs as authorization and do not expose these methods until Phase 4 security gates.

## Planned (not implemented)
Versioned base /api/v1. Account create/read/history and controlled funding; transfer and reversal; scoped transaction and journal reads; reconciliation reports/admin triggers; operational demo metrics. Define exact request/response contracts at each approved phase. Transfer DTO: sourceAccountId, destinationAccountId, currency="INR", amountMinor (integer). Require Idempotency-Key for mutating financial operations. Proposed outcomes: 201 committed, replay stored status/body, 400 malformed, 401/403 auth, 409 key conflict or invalid state, 422 domain rejection, 503 bounded infrastructure failures. Avoid leaking other owners' records. No public mutations until authentication and ownership authorization tested. Structured errors use stable codes and safe messages, no SQL details.
