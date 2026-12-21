# Accounting model

## Currency and amounts
LedgerCore is a simulated single-currency ledger, INR. A minor unit is one paise; 100 minor units = ₹1. No floating-point arithmetic for balances, amounts, or aggregates. API values are integer minor units (reject fractions, strings unless explicitly supported, exponent/coercion ambiguity, out-of-range values). Java long is bounded; DB BIGINT. Each operation must be 1..1,000,000,000,000 minor units (₹0.01 through ₹10 billion); each normal balance 0..1,000,000,000,000,000 minor units. These are chosen simulation caps, not real banking limits. Use exact checked arithmetic and DB constraints; aggregate SQL sums with numeric, not unsafe casts.

## Account types
The ledger represents the platform's simulated reserve and claims owed to its users.

| Type | Normal balance | Debit | Credit |
|---|---|---|---|
| SYSTEM_RESERVE (asset, simulated) | Debit | Increases | Decreases |
| USER_LIABILITY | Credit | Decreases | Increases |

Every posting has positive magnitude and explicit DEBIT/CREDIT. V2 enables FUND; V3 adds TRANSFER; V5 adds REVERSAL. Withdrawal remains planned. Balance = debit sum minus credit sum for reserve; credit sum minus debit sum for liability. The user has a claim on the simulated reserve, not actual money. Reserve equals aggregate user liability balances; initial zero; no fees, holds, FX, interest or overdrafts. Available balance equals normal liability balance (no pending hold model).

## Examples in minor units
| Operation | Debit | Credit | Balance effect |
|---|---|---|---|
| Fund Alice 10,000 | Reserve 10,000 | Alice 10,000 | Both +10,000 |
| Alice pays Bob 2,500 | Alice 2,500 | Bob 2,500 | Alice 7,500, Bob 2,500, reserve unchanged |
| Bob withdraws 500 | Bob 500 | Reserve 500 | Bob 2,000, reserve 9,500 |
| Reverse Alice's transfer (only if Bob still holds >=2,500) | Bob 2,500 | Alice 2,500 | Restores original transfer amounts; in example after withdrawal it must be rejected |

Funding is a simulated operation; Phase 4A exposes only keyed funding through the authenticated ADMIN route. Withdrawal remains unimplemented. No operation directly edits balances. Internal transfers require distinct active user accounts; insufficient funds are rejected under database locks. Withdrawal is not initially exposed if scope is reduced. If introduced it uses the same posting path. Reversal is a new balanced journal linked uniquely to an eligible original transfer, requires current recipient balance and authorization; original remains intact. No partial reversal, funding reversal or reversal of reversal is supported.

## Critical invariants and enforcement plan
| Invariant | Application | Database / transaction |
|---|---|---|
| Single currency, amounts positive and bounded | validate exact INR, integer values | CHECK, currency FK, BIGINT |
| Journal debit = credit; exactly 2 operation postings | construct from explicit template | seal trigger verifies exact two-posting template; deferred commit check requires sealed journal (V2/V3) |
| Journal linked to exactly one successful transaction | write complete operation together | FK + unique + deferred existence validation (V2) |
| Posted historical rows immutable | never update/delete; compensate | sealing + row/truncate guards (V2); runtime role boundary documented |
| Projection equals ledger-derived normal balance | compare independent derivation | database-maintained projection, bounded CHECK, atomic seal/commit and independent view (V2) |
| User normal balance >= 0 | no racy precheck | V3 seal checks locked source balance; DB CHECK |
| Reserve equals total user claims | templates maintain equality | Phase 3B independently derived sum check; not global lock on ordinary transfer |
| No additional effect on retry | scoped key + canonical hash for keyed service | V4 unique key; atomic outcome and writes; immutable terminal result |
| No duplicate reversal | eligibility + original reference | V5 unique reversal_of; exact original match and canonical account locks |
| Authorization | validate actor before access | least-privilege roles, all reads scoped |

V2/V3 enforce funding and transfer invariants; the reserve is seeded at zero and each user gets a zero projection on creation. The database increments both balances only when an exact funding journal is sealed; a transfer decrements source and increments destination, leaving reserve and total claims unchanged. Neither account may exceed the bound. Direct projection DML is rejected under ordinary development permissions, and a separate restricted runtime identity is needed before deployment. V4 adds durable idempotency for keyed funding and transfers; unkeyed internal calls do not deduplicate. V5 adds keyed full compensating reversal with the same transfer balance deltas and unchanged reserve. Withdrawal remains unimplemented. Phase 4A enforces authenticated ownership before keyed transfers and administrator-only funding/reversal; the DB seal remains the balance authority.
