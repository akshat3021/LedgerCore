# Accounting model

## Currency and amounts
LedgerCore is a simulated single-currency ledger, INR. A minor unit is one paise; 100 minor units = ₹1. No floating-point arithmetic for balances, amounts, or aggregates. API values will be integer minor units (reject fractions, strings unless explicitly supported, exponent/coercion ambiguity, out-of-range values). Java long is bounded; DB BIGINT. Each operation must be 1..1,000,000,000,000 minor units (₹0.01 through ₹10 billion); each normal balance 0..1,000,000,000,000,000 minor units. These are chosen simulation caps, not real banking limits. Use exact checked arithmetic and DB constraints; aggregate SQL sums with numeric, not unsafe casts.

## Account types
The ledger represents the platform's simulated reserve and claims owed to its users.

| Type | Normal balance | Debit | Credit |
|---|---|---|---|
| SYSTEM_RESERVE (asset, simulated) | Debit | Increases | Decreases |
| USER_LIABILITY | Credit | Decreases | Increases |

Every posting has positive magnitude and explicit DEBIT/CREDIT. Balance = debit sum minus credit sum for reserve; credit sum minus debit sum for liability. The user has a claim on the simulated reserve, not actual money. Reserve equals aggregate user liability balances; initial zero; no fees, holds, FX, interest or overdrafts. Available balance equals normal liability balance (no pending hold model).

## Examples in minor units
| Operation | Debit | Credit | Balance effect |
|---|---|---|---|
| Fund Alice 10,000 | Reserve 10,000 | Alice 10,000 | Both +10,000 |
| Alice pays Bob 2,500 | Alice 2,500 | Bob 2,500 | Alice 7,500, Bob 2,500, reserve unchanged |
| Bob withdraws 500 | Bob 500 | Reserve 500 | Bob 2,000, reserve 9,500 |
| Reverse Alice's transfer (only if Bob still holds >=2,500) | Bob 2,500 | Alice 2,500 | Restores original transfer amounts; in example after withdrawal it must be rejected |

Funding/withdrawal are controlled administrative simulation actions, not direct balance edits. Every transfer requires distinct eligible user accounts; no overdraft. Withdrawal is not initially exposed if scope is reduced. If introduced it uses the same posting path. Reversal is a new balanced journal linked uniquely to an eligible original transfer, requires current recipient balance and authorization; original remains intact. No partial reversal initially.

## Critical invariants and enforcement plan
| Invariant | Application | Database / transaction |
|---|---|---|
| Single currency, amounts positive and bounded | validate exact INR, integer values | CHECK, currency FK, BIGINT |
| Journal debit = credit; >=2 postings | construct from explicit template | deferred trigger at COMMIT (Phase 1) |
| Journal linked to exactly one successful transaction | write complete operation together | FK + unique + deferred existence validation |
| Posted historical rows immutable | never update/delete; compensate | sealing + triggers + role permissions |
| Projection equals ledger-derived normal balance | update using checked arithmetic and locked rows | CHECK balance bounds; atomic commit; independent reconciliation |
| User normal balance >= 0 | check while holding row lock | row lock + DB CHECK |
| Reserve equals total user claims | templates maintain equality | sum check in reconciliation snapshot; not global lock on ordinary transfer |
| No additional effect on retry | scoped key + canonical hash | unique key; atomic outcome and writes |
| No duplicate reversal | eligibility + original reference | unique reversal_of; transaction lock |
| Authorization | validate actor before access | least-privilege roles, all reads scoped |

The reference currency row, amount policy and Phase 0 unit tests do not yet enforce ledger-wide invariants. Every remaining enforcement item is a Phase 1–4 requirement.
