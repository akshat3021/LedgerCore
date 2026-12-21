# Architecture

## Decision record (Phase 0)
A modular monolith and a single PostgreSQL database provide one transaction boundary for ledger state, projections, request deduplication and the outbox. Spring JDBC is chosen over JPA for explicit SQL, predictable lock order and visibility of writes. A managed transaction via Spring's JDBC transaction manager will own the complete business operation. The Java 21 LTS release target (JDK 21–25 accepted) and Spring Boot 3.5 line are conservative and cross-platform; Boot 3.5.16 supports Java 21 and Maven >= 3.6.3. Maven 3.9.11 is pinned by the wrapper; Boot manages dependency versions. PostgreSQL 17 is the local/CI target. Flyway includes its PostgreSQL module; there is no automatic schema generation. No broker, cache, container orchestration or microservices.

References: https://docs.spring.io/spring-boot/3.5/system-requirements.html ; https://docs.spring.io/spring-boot/3.5/how-to/data-initialization.html ; https://maven.apache.org/tools/wrapper/

## Application boundaries
Base package `com.akshat.ledgercore`. The entry point, security shell, monetary policy, configuration, reference migration, sealed ledger schema, internal account/funding/transfer services, durable keyed execution and compensating reversals, plus read-only reconciliation and the authenticated HTTP boundary, are implemented. Add packages as real functionality arrives, not empty placeholder classes.

| Package (planned unless implemented) | Ownership |
|---|---|
| ledger (implemented funding, transfers and reversals) | monetary policy; FundingService, TransferService and IdempotentLedgerService orchestrate sealed journals through LedgerRepository |
| account (implemented create/read only) | account creation, metadata/balance snapshot and internal reserve lookup; HTTP ownership policy in api |
| idempotency (implemented in ledger package) | IdempotentLedgerService, LedgerRequest fingerprint and IdempotencyRepository |
| persistence | shared SQL conventions; JDBC repositories with their owning domain |
| api (implemented) | validated DTOs and stable error contracts |
| security (Phase 4A implemented) | authentication, authorization, owner/admin scope |
| reconciliation (implemented) | independent read-only snapshot, discrepancy evidence |
| outbox (implemented) | durable event enqueue, lease/retry, local receipt and admin monitor |
| observability (in outbox) | database queue snapshot and JVM counters/timer; safe public health |

```mermaid
flowchart TD
  C[Client / developer dashboard] --> A[API + authorization]
  A --> T[Transaction orchestrator]
  T --> I[Idempotency repository]
  T --> L[Accounts + ledger writer]
  T --> O[Outbox event]
  I --> P[(PostgreSQL)]
  L --> P
  O --> P
  R[Independent reconciliation] --> P
  W[Lease worker] --> O
  W --> S[Local receipt store]
  S --> P
```

Phase 4A introduces an explicit authenticated /api/v1 allowlist. Health alone stays public. No public deployment approved.

## Accounting schema (V1–V7 implemented; later tables planned)
All timestamps are timestamptz. Application-assigned UUIDs identify accounts, operations, journals and postings. Currency is INR; composite keys enforce currency consistency. Amounts and projections use BIGINT; the independently derived balance view uses NUMERIC aggregation.

| Table / view | Status and responsibility |
|---|---|
| ledger_currency | V1; single INR reference, read-only ordinary DML after V2 |
| account | V2; one SYSTEM_RESERVE, USER_LIABILITY account with non-null owner; ACTIVE only; immutable metadata in Phase 1A |
| account_balance | V2; one trigger-initialized projection per account, bounded 0..10^15, trigger-maintained |
| financial_transaction | V2/V3/V5; FUND, TRANSFER, REVERSAL, unique original-transfer link, source/destination composite FKs, amount 1..10^12, actor UUID, immutable |
| journal | V2; unique transaction reference; DRAFT -> POSTED exactly once, generated posted_at |
| posting | V2; immutable positive debit/credit entries, same-currency composite FKs, uniqueness by journal/account/direction |
| ledger_derived_balance | V2; independent read-only projection from posted entries, including zero-balance accounts |
| idempotency_record | V4; unique actor/operation/key, versioned fingerprint, immutable terminal result, unique transaction reference |
| api_principal | V6; UUID, role, unique token digest, enabled flag; owner-managed credentials |
| reconciliation_run (future, if needed) | durable audit storage deferred; Phase 3B returns an in-memory report |
| outbox_event | V7; stable financial transaction UUID, posted timestamp, queue and lease/retry state |
| outbox_receipt | V7; immutable local consumption receipt deduplicated by event ID |

## Internal Spring services (Phase 1B)
`AccountService` creates user accounts and reads account snapshots; a package-local JDBC repository handles INSERT and a single joined account/projection SELECT. The left join detects a missing projection as an invariant failure, not as a missing account. Account IDs are generated by the server; accounts belonging to the same owner remain distinct. The system reserve is found by type and currency, not a hard-coded UUID in Java.

`FundingService` validates non-null destination/actor, exact INR and bounded positive long amount, verifies an active liability destination, then calls the shared package-local `LedgerRepository`. The repository inserts the business transaction, draft journal and exact two postings, then seals with UPDATE ... RETURNING posted_at. It returns immutable receipt facts (IDs, actor, currency, amount, DB-generated posted timestamp), never a stale or uncommitted balance promise. Java does not update account_balance or acquire additional, differently ordered account locks. The V3 seal validates and locks actual account rows and updates the bounded projections at seal time. The service deliberately performs no racy balance-cap precheck: database rejection propagates and rolls back.

Public service methods are Spring-managed: writes use default REQUIRED propagation, reads are read-only transactions. A standalone call returns only after Spring commits; within an existing transaction the receipt is provisional until that transaction commits. Unchecked validation/JDBC errors propagate; no exception is swallowed or retried, and legacy unkeyed calls create distinct transactions; use the keyed service for replay. Actor/owner UUIDs are trusted internal metadata, not authentication. Since Phase 4A only keyed writes are exposed via an authenticated HTTP controller; legacy unkeyed operations remain trusted internal calls.

## Transfer service (Phase 2A)
`TransferService` validates distinct eligible user accounts, currency and bounded positive amounts. It calls the same JDBC writer as funding, using the TRANSFER kind. The seal is the sole balance authority: locks accounts in PostgreSQL UUID order, then checks live source and destination balances, then applies the exact debit/credit deltas. SQLSTATE P2001 alone maps to InsufficientFundsException; other database failures propagate. A failed seal aborts the SQL transaction and all earlier rows roll back. No Java-side balance precheck, direct balance edits or automatic retry. Legacy unkeyed calls do not deduplicate. Multiple operations in one caller transaction may still create deadlocks across different account pairs.

## Durable idempotency (Phase 2B)
The separate keyed service shares validation and the journal writer with the legacy inner services. Validate account metadata and request shape before claiming. Keys are case-sensitive, 1–128 ASCII letters/digits or ._:-, scoped to actor UUID and operation. Hash the UTF-8 canonical form `v1|kind|actor|source|destination|currency|amountMinor` (lowercase UUID format, canonical positive decimal amount) with SHA-256. PostgreSQL checks the success link against the same fingerprint and immutable posted transaction. No raw key logging or expiry.

Under READ COMMITTED, INSERT ON CONFLICT DO NOTHING claims the key. The unique constraint waits for a competing transaction; use a separate SELECT afterward to see its committed terminal outcome. The loser of a rollback can insert the claim. A different fingerprint raises IdempotencyConflictException. A successful claim and ledger write commit together, and both first response and replay read immutable receipt values from the database. The nested JDBC savepoint covers only ledger writes: P2001/P2002 roll them back and record the corresponding rejection in the surrounding claim transaction. Unexpected failures propagate and roll back everything. No independently committed pending claim, no stale in-memory cache, no automatic retries. Receipts within a caller transaction remain provisional until commit; no claim of exactly-once network delivery.

## Compensating reversals (Phase 3A)
`IdempotentLedgerService.reverse(key, originalTransactionId, actor)` resolves a sealed TRANSFER to its immutable amount, currency and swapped accounts. No caller-provided amount or recipient is accepted. V5 requires a unique non-null original link for REVERSAL, no link for other kinds, and validates the exact compensation at seal. The unique index waits for a competing reversal insert; a committed winner causes the nested attempt to return ALREADY_REVERSED, while a rollback releases the link. The original is immutable, so no separate original-row mutation or lock is needed. Both accounts are locked in the existing canonical order; insufficient current recipient balance is a durable rejection. The fingerprint appends `|originalTransactionId` only for REVERSAL, preserving all V4 hashes. Posted receipts expose the nullable original link. No partial reversal, funding reversal or reversal of reversal.

## V2–V5 write protocol
Within one database transaction: insert account (when needed; projected balance initialized at zero), insert FUND, TRANSFER or REVERSAL financial_transaction, insert DRAFT journal, insert source DEBIT and destination CREDIT for the exact transaction amount, then update journal.state to POSTED. The seal locks the two account rows in PostgreSQL UUID order using FOR NO KEY UPDATE, which is compatible with foreign-key KEY SHARE locks. It rejects any template other than exactly those two postings and stamps posted_at. An AFTER trigger increments both projections for FUND, or subtracts from source and adds to destination for TRANSFER or REVERSAL. V3–V5 read both current balances while holding the canonical locks, rejecting insufficient funds with SQLSTATE P2001 before sealing. Deferred constraint triggers reject a financial transaction or draft without a posted journal at COMMIT. A caller cannot append entries to a sealed journal. All changes roll back together on error.

The shared repository is internal; only the explicit FUND, TRANSFER and REVERSAL templates are allowed. Additional kinds and account lifecycle changes require versioned migrations and new tests. Extending standard DRAFT/POSTED rules does not require rewriting V1 or V2. Projection consistency is maintained via the trusted seal trigger and checked independently with ledger_derived_balance; the view is not an automatic repair. The database owner can override DDL, so future application runtime role isolation is essential (see docs/DATABASE_ROLES.md). Phase 4A adds the HTTP authorization boundary without changing this write protocol.

Index choices: unique (journal_id, account_id, direction) supports journal lookup; posting(account_id) supports derivation/history. The V4 primary key and unique transaction reference support idempotency lookups. V5 adds the unique reversal_of index; add history indexes when corresponding queries exist.


## Independent reconciliation (Phase 3B)
`ReconciliationService.reconcile()` opens a separate read-only REPEATABLE READ transaction. A first query establishes the snapshot with a database statement timestamp and account/transaction counts. Independent SQL aggregates posted entries numerically, compares projections (including missing rows), checks reserve count and derived claims, validates journal cardinality/exact posting templates and account types, reversal linkage/uniqueness, and terminal idempotency outcomes/fingerprints. It does not use ledger_derived_balance or a write-path function. Every mismatch is a critical finding with code, affected UUID/currency, expected and actual evidence; no raw idempotency key is exposed. Empty findings mean consistent within these checks, not a guarantee against privileged coordinated tampering.

The report is an immutable, on-demand result; no migration, persistent audit table, scheduler, automatic repair or alert. Phase 4A exposes it to ADMIN only. Persisted audit storage and operator policy can be designed when admin access is approved. Standalone calls are recommended: REQUIRES_NEW consumes another pool connection when nested inside a caller transaction. Full ledger scans and the unbounded discrepancy list are intended for the bounded simulator, not an unbounded production ledger.


## Phase 4A: HTTP identity and access
A header-only opaque bearer token is a 256-bit randomly generated local credential. The migration owner provisions a principal UUID, disjoint USER/ADMIN role, digest and enabled flag in V6. The filter hashes the token's ASCII representation, resolves only enabled credentials and sets an authenticated principal with no secret in the security context. Spring Security permits exact business methods/routes; everything else is denied. No session, Basic, cookies, registration or default credential.

The API controller derives all actor/owner UUIDs from the principal. A USER may create/read own accounts, read history and posted transaction/journal facts where they own a participant, and transfer from an owned account to a known valid user account. Ownership is immutable, so the authorization check before the standalone keyed service remains valid during the operation. ADMIN alone can fund, compensate and inspect reconciliation, not use USER endpoints. Every request, including replay, rechecks the credential and ownership. A disabled credential cannot begin another authenticated request; an already-authorized request may finish.

DTOs reject extra fields, ambiguous amounts and duplicate/trailing JSON. Stable error codes avoid leaking JDBC details. Bounded UUID-cursor history queries scope every selected row. Historical transaction reads show counterparty account identifiers and exact posting facts, not other owners' identities or balances. Recipient existence may be inferred by a transfer attempt; no global user search. Phase 4A does not change V1–V5, domain writers, fingerprint or database isolation. Phase 4B adds the outbox; deployment controls remain separate work. See [API](docs/API.md) and [credential guide](docs/AUTHENTICATION.md).


## Phase 4B: transactional outbox and operational telemetry
V7 enqueues one logical posted event in the journal seal transaction using a narrow SECURITY DEFINER trigger. Event ID is the immutable financial transaction UUID. Prior posted journals are backfilled with original occurred time and current queue time. The worker is opt-in, claims with PostgreSQL SKIP LOCKED and a 30-second DB-clock lease, and records a deduplicated local receipt in a separate transaction before acknowledging the claim. Fencing tokens reject stale updates; bounded retries and exhausted-lease recovery preserve terminal failures. No external I/O occurs in the ledger writer. Admin gets actual queue counts and local JVM metrics, not estimated throughput. See [OUTBOX.md](docs/OUTBOX.md) for the state machine, failure semantics and limitations.

## Phase 5: local developer dashboard

Spring Boot serves four exact, public static GET paths (no financial data). A same-origin JavaScript client discovers its verified role through GET /api/v1/session, sends explicit bearer headers and leaves authorization to the existing API. No cookie, browser storage, external resources or frontend build dependency. A restrictive CSP limits script/style/API origins and prohibits framing. Financial replay captures the serialized request and idempotency key before sending; the four-request replay uses identical payloads. Integer paise are validated before serialization and formatted without floating-point arithmetic. USER and ADMIN views are separate; reconciliation and outbox data come from existing read-only endpoints. See [dashboard guide](docs/DASHBOARD.md).

## Phase 7 local deployment boundary
Optional Compose uses a dedicated ledgercore_demo PostgreSQL volume without a host DB port. A one-shot Flyway launcher runs as the non-superuser migration owner and applies existing runtime grants; only after success does the non-root API start under the restricted identity with Flyway disabled. The Docker host publishes HTTP only at loopback; there is no public hosting or new API. See [deployment guide](docs/DEPLOYMENT.md) for lifecycle and constraints.
