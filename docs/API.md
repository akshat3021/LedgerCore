# API

## Implemented HTTP (Phase 0–3B)
`GET /actuator/health`: responds 200 with {"status":"UP"} when the application is running and backing DB is healthy; details hidden. Other paths (including unknown paths) are denied by the security chain. No financial endpoints, login or administrative credential exists. V2–V5 provide an internal database funding, transfer, reversal and keyed replay protocol, now called by Java services, not a public HTTP API. Do not publish this as a usable transaction engine.

## Internal application services (Phase 3B)
These are trusted Spring bean calls, **not network endpoints**.

| Method | Return / validation |
|---|---|
| AccountService.createUserAccount(UUID ownerId) | AccountSnapshot with zero normal balance; server-assigned account UUID; owner required |
| AccountService.getAccount(UUID accountId) | AccountSnapshot; AccountNotFoundException if missing; account ID required |
| AccountService.getSystemReserve(String currency) | Single system reserve AccountSnapshot, INR only |
| FundingService.fund(UUID destinationAccountId, UUID actorId, String currency, long amountMinor) | FundingReceipt containing committed/sealed journal and transaction IDs, amount, currency, actor, source/destination, timestamp; active user destination only |
| TransferService.transfer(UUID sourceId, UUID destinationId, UUID actorId, String currency, long amountMinor) | TransferReceipt; distinct active user accounts, locked source balance must cover amount; reserve unchanged |
| IdempotentLedgerService.fund(String key, UUID destination, UUID actor, String currency, long amountMinor) | IdempotentResult (Posted or Rejected); replay-safe funding |
| IdempotentLedgerService.transfer(String key, UUID source, UUID destination, UUID actor, String currency, long amountMinor) | IdempotentResult (Posted or Rejected); replay-safe transfer |
| IdempotentLedgerService.reverse(String key, UUID originalTransactionId, UUID actor) | IdempotentResult; full compensation of a sealed transfer using its exact immutable facts; original link in Posted receipt |

InsufficientFundsException identifies a rejected transfer from the locked balance. Other SQL failures are not classified as insufficient funds. Invalid arguments raise IllegalArgumentException; missing accounts raise AccountNotFoundException; unexpected invariant/database errors propagate. When participating in an outer transaction, receipts are provisional until its commit. Use the keyed service for replay-safe writes; legacy unkeyed methods intentionally do not deduplicate. Identical valid requests under the same actor/operation/key return the same Posted receipt or Rejected reason (INSUFFICIENT_FUNDS/BALANCE_LIMIT/ALREADY_REVERSED (reversal only)); a different fingerprint raises IdempotencyConflictException. Key syntax: 1–128 ASCII letters, digits, ._:-; case-sensitive with no expiry. Validation failures reserve no key. Unexpected database failures roll back the claim; no automatic retries. Do not accept client-supplied owner/actor IDs as authorization and do not expose these methods until Phase 4 security gates.

A reversal cannot target funding, another reversal, an unknown or unsealed transfer. Invalid original references fail before claiming the key. A committed reversal blocks all further compensations of that transfer; identical-key replay returns the original receipt. A rejected attempt does not consume the original link.

| Additional internal method | Return |
|---|---|
| ReconciliationService.reconcile() | ReconciliationReport; snapshot timestamp, counts, immutable discrepancy list (code, subject, expected, actual), consistent() |

On-demand audit is read-only and uses a distinct repeatable-read transaction (committed state, not caller uncommitted changes). SQL/infrastructure failures propagate; they do not return a clean report. No persisted report or admin endpoint yet.

## Planned (not implemented)
Versioned base /api/v1. Account create/read/history and controlled funding; transfer and reversal; scoped transaction and journal reads; reconciliation reports/admin triggers; operational demo metrics. Define exact request/response contracts at each approved phase. Transfer DTO: sourceAccountId, destinationAccountId, currency="INR", amountMinor (integer). Require Idempotency-Key for mutating financial operations. Proposed outcomes: 201 committed, replay stored status/body, 400 malformed, 401/403 auth, 409 key conflict or invalid state, 422 domain rejection, 503 bounded infrastructure failures. Avoid leaking other owners' records. No public mutations until authentication and ownership authorization tested. Structured errors use stable codes and safe messages, no SQL details.
