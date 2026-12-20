# Architecture

## Decision record (Phase 0)
A modular monolith and a single PostgreSQL database provide one transaction boundary for ledger state, projections, request deduplication and the future outbox. Spring JDBC is chosen over JPA for explicit SQL, predictable lock order and visibility of writes. A managed transaction via Spring's JDBC transaction manager will own the complete business operation. The Java 21 LTS release target (JDK 21–25 accepted) and Spring Boot 3.5 line are conservative and cross-platform; Boot 3.5.16 supports Java 21 and Maven >= 3.6.3. Maven 3.9.11 is pinned by the wrapper; Boot manages dependency versions. PostgreSQL 17 is the local/CI target. Flyway includes its PostgreSQL module; there is no automatic schema generation. No broker, cache, container orchestration or microservices.

References: https://docs.spring.io/spring-boot/3.5/system-requirements.html ; https://docs.spring.io/spring-boot/3.5/how-to/data-initialization.html ; https://maven.apache.org/tools/wrapper/

## Application boundaries
Base package `com.akshat.ledgercore`. The entry point, security shell, monetary policy, configuration, reference migration and sealed funding schema are implemented. The financial Java service layer is not yet implemented. Add packages as real functionality arrives, not empty placeholder classes.

| Package (planned unless implemented) | Ownership |
|---|---|
| ledger (monetary policy implemented) | money, accounts and posting invariants; posting writer |
| account | account lifecycle and read/ownership policy |
| transaction | orchestration, transfers and reversals |
| idempotency | request fingerprint and durable replay |
| persistence | shared SQL conventions; JDBC repositories with their owning domain |
| api | validated DTOs and stable error contracts |
| security (foundation implemented) | authentication, authorization, owner/admin scope |
| reconciliation | consistent read snapshot and discrepancy report |
| outbox | durable event enqueue/publisher |
| observability | actual counters, timers, safe health and metrics |

```mermaid
flowchart TD
  C[Client / developer dashboard] --> A[API + authorization]
  A --> T[Transaction orchestrator]
  T --> I[Idempotency repository]
  T --> L[Accounts + ledger writer]
  T --> O[Future outbox]
  I --> P[(PostgreSQL)]
  L --> P
  O --> P
  R[Independent reconciliation] --> P
  W[Future publisher] --> O
```

Only health is exposed through Phase 1A. No network business endpoint before authorization boundaries are implemented and tested.

## Accounting schema (V1–V2 implemented; later tables planned)
All timestamps are timestamptz. Application-assigned UUIDs identify accounts, operations, journals and postings. Currency is INR; composite keys enforce currency consistency. Amounts and projections use BIGINT; the independently derived balance view uses NUMERIC aggregation.

| Table / view | Status and responsibility |
|---|---|
| ledger_currency | V1; single INR reference, read-only ordinary DML after V2 |
| account | V2; one SYSTEM_RESERVE, USER_LIABILITY account with non-null owner; ACTIVE only; immutable metadata in Phase 1A |
| account_balance | V2; one trigger-initialized projection per account, bounded 0..10^15, trigger-maintained |
| financial_transaction | V2; FUND only, source/destination composite FKs, amount 1..10^12, actor UUID, immutable |
| journal | V2; unique transaction reference; DRAFT -> POSTED exactly once, generated posted_at |
| posting | V2; immutable positive debit/credit entries, same-currency composite FKs, uniqueness by journal/account/direction |
| ledger_derived_balance | V2; independent read-only projection from posted entries, including zero-balance accounts |
| idempotency_record | Phase 2; scoped key, versioned fingerprint, durable outcome |
| reconciliation_run | Phase 3; independent consistent snapshot discrepancies |
| outbox_event | Phase 4; durable event and lease/retry state |

## V2 write protocol
Within one database transaction: insert account (when needed; projected balance initialized at zero), insert FUND financial_transaction, insert DRAFT journal, insert reserve DEBIT and user CREDIT for the exact transaction amount, then update journal.state to POSTED. The seal locks the two account rows in PostgreSQL UUID order using FOR NO KEY UPDATE, which is compatible with foreign-key KEY SHARE locks. It rejects any template other than exactly those two postings and stamps posted_at. An AFTER trigger increments both current locked balance projections. Deferred constraint triggers reject a financial transaction or draft without a posted journal at COMMIT. A caller cannot append entries to a sealed journal. All changes roll back together on error.

There is deliberately no generic posting API or support for other transaction kinds yet. Additional kinds and account lifecycle changes require versioned migrations and new tests. Extending standard DRAFT/POSTED rules does not require rewriting V1 or V2. Projection consistency is maintained via the trusted seal trigger and checked independently with ledger_derived_balance; the view is not an automatic repair. The database owner can override DDL, so future application runtime role isolation is essential (see docs/DATABASE_ROLES.md). No client-facing authorization or service API in Phase 1A.

Index choices: unique (journal_id, account_id, direction) supports journal lookup; posting(account_id) supports derivation/history. Add transfer history, idempotency and reversal indexes when corresponding queries exist.
