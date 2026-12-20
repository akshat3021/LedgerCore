# API

## Implemented (Phase 0–1A)
`GET /actuator/health`: responds 200 with {"status":"UP"} when the application is running and backing DB is healthy; details hidden. Other paths (including unknown paths) are denied by the security chain. No financial endpoints, login or administrative credential exists. V2 provides an internal database funding protocol, not a public HTTP API. Do not publish this as a usable transaction engine.

## Planned (not implemented)
Versioned base /api/v1. Account create/read/history and controlled funding; transfer and reversal; scoped transaction and journal reads; reconciliation reports/admin triggers; operational demo metrics. Define exact request/response contracts at each approved phase. Transfer DTO: sourceAccountId, destinationAccountId, currency="INR", amountMinor (integer). Require Idempotency-Key for mutating financial operations. Proposed outcomes: 201 committed, replay stored status/body, 400 malformed, 401/403 auth, 409 key conflict or invalid state, 422 domain rejection, 503 bounded infrastructure failures. Avoid leaking other owners' records. No public mutations until authentication and ownership authorization tested. Structured errors use stable codes and safe messages, no SQL details.
