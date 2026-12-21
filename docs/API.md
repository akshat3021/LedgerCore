# API

## Implemented HTTP (Phase 5)

`GET /actuator/health` is public and hides details. All financial paths use explicit `Authorization: Bearer <64 lowercase hex characters>`; credentials are provisioned out of band as described in [AUTHENTICATION.md](AUTHENTICATION.md). No cookie or Basic authentication. All other methods/paths are denied. The service binds to loopback by default; no public deployment is approved.

| Method and path (prefix /api/v1) | Role | Request / response |
|---|---|---|
| GET /session | USER or ADMIN | Authenticated principal UUID and role only; no session credential issued |
| POST /accounts | USER | No body or empty object; create own zero-balance account, 201; not idempotent |
| GET /accounts | USER | Own account page |
| GET /accounts/{id} | USER | Own current balance and metadata |
| GET /accounts/{id}/transactions | USER | Own account's posted history page |
| GET /transactions/{id} | USER | Posted transaction if caller owns either participant |
| GET /transactions/{id}/journal | USER | Same scope; journal and two postings |
| POST /transfers | USER | sourceAccountId, destinationAccountId, currency, amountMinor; owned source, user recipient |
| POST /admin/funding | ADMIN | destinationAccountId, currency, amountMinor |
| POST /admin/reversals | ADMIN | originalTransactionId only |
| GET /admin/reconciliation | ADMIN | Independent read-only accounting report; empty discrepancies means consistent within checks |
| GET /admin/outbox | ADMIN | Actual durable queue counts and current process worker telemetry |
| GET /admin/outbox/events | ADMIN | Recent event metadata, limit 1–100 (default 50) |

Account pages/history support `limit` (1–100, default 50) and optional UUID `after`. Responses have items and nullable nextAfter. Order is by UUID, not chronology; pages are independent reads. Account responses omit owner UUID; posted history omits actor UUID; participants can see both account identifiers and posting directions, not counterparties' balances. Own account creation does not accept owner/actor from the client. A USER cannot fund or reverse; an ADMIN does not inherit USER account/transfer access.

All three financial POSTs require `Idempotency-Key` (see syntax below). JSON amounts must be integer tokens in the exact positive range; decimals, exponents, strings, null, overflow, duplicate/unknown properties and trailing JSON are rejected. Currency must be INR. Example transfer:

```json
{"sourceAccountId":"<own account UUID>","destinationAccountId":"<recipient account UUID>","currency":"INR","amountMinor":2500}
```

| Status | Meaning |
|---|---|
| 201 | Committed immutable Posted receipt, including replay; actor derived from authenticated principal |
| 400 | INVALID_REQUEST (including ineligible original reversal) |
| 401 | UNAUTHENTICATED; Bearer challenge |
| 403 | FORBIDDEN; wrong role or denied route |
| 404 | NOT_FOUND; missing or foreign private resource; invalid destination account type |
| 409 | IDEMPOTENCY_CONFLICT or ALREADY_REVERSED |
| 422 | INSUFFICIENT_FUNDS or BALANCE_LIMIT |
| 503 | AUTH_UNAVAILABLE or DATABASE_UNAVAILABLE; no automatic retry |

Errors above carry a stable JSON code without SQL details. Matching replay returns the same status and receipt/rejection; reauthorization occurs each request. No account-creation deduplication. Standard framework errors (e.g. unsupported media type) may use its sanitized error response. Unexpected internal bugs are not business rejections.

See [OUTBOX.md](OUTBOX.md) for event semantics and monitoring fields. No HTTP worker controls or public telemetry.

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

InsufficientFundsException identifies a rejected transfer from the locked balance. Other SQL failures are not classified as insufficient funds. Invalid arguments raise IllegalArgumentException; missing accounts raise AccountNotFoundException; unexpected invariant/database errors propagate. When participating in an outer transaction, receipts are provisional until its commit. Use the keyed service for replay-safe writes; legacy unkeyed methods intentionally do not deduplicate. Identical valid requests under the same actor/operation/key return the same Posted receipt or Rejected reason (INSUFFICIENT_FUNDS/BALANCE_LIMIT/ALREADY_REVERSED (reversal only)); a different fingerprint raises IdempotencyConflictException. Key syntax: 1–128 ASCII letters, digits, ._:-; case-sensitive with no expiry. Validation failures reserve no key. Unexpected database failures roll back the claim; no automatic retries. The Phase 4A controller derives actor/owner from authentication and authorizes before invoking these methods; legacy trusted calls remain internal.

A reversal cannot target funding, another reversal, an unknown or unsealed transfer. Invalid original references fail before claiming the key. A committed reversal blocks all further compensations of that transfer; identical-key replay returns the original receipt. A rejected attempt does not consume the original link.

| Additional internal method | Return |
|---|---|
| ReconciliationService.reconcile() | ReconciliationReport; snapshot timestamp, counts, immutable discrepancy list (code, subject, expected, actual), consistent() |

On-demand audit is read-only and uses a distinct repeatable-read transaction (committed state, not caller uncommitted changes). SQL/infrastructure failures propagate; they do not return a clean report. No persisted report; Phase 4A exposes the report only to ADMIN.

## Planned (not implemented)
Phase 6 verified service-layer performance; Phase 7 packages the local deployment. Public demo isolation, rate limits and TLS remain future work; no public deployment approved.
