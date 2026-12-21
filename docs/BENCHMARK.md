# Reproducible PostgreSQL benchmark

The opt-in benchmark measures the **keyed transfer service** through its Spring transaction proxy against PostgreSQL. Each measured transfer returns after the standalone transaction commits (including durable business rejection or replay). It does not time HTTP, token lookup, browser rendering, or external event delivery. The worker is off via the existing test initializer to isolate writes and keep pending outbox assertions deterministic.

## Run on Windows

Stop other workload generators and use a **dedicated disposable** database named `ledgercore_test`. Never benchmark the demo or shared database. Set your existing LEDGER_DB_URL, LEDGER_DB_USER, LEDGER_DB_PASSWORD in this CMD. The test guard rejects other database names and connection overrides. No credentials are printed to the report.

```cmd
cd /d F:\LedgerCore
mvnw.cmd -Ppostgres-it clean verify
mvnw.cmd -Ppostgres-it -Dit.test=LedgerBenchmark -Dledger.benchmark=true verify
type target\ledger-benchmark.json
```

Default: 256 measured requests per workload, two trials, four JDBC connections, 64 warm-up requests. For a quick run use `-Dledger.benchmark.requests=64 -Dledger.benchmark.trials=1`; request count must be 32–2048 and divisible by eight, trials 1–3. The class intentionally does not match the ordinary Failsafe discovery pattern; explicit selection and opt-in are required. A failed build is not benchmark evidence. Only read the JSON after BUILD SUCCESS (an earlier report can survive a failure before the benchmark begins; use clean or delete the old report first). No wall-clock pass threshold is enforced.

Tests and benchmark retain immutable simulated history. Each trial creates fresh owners/pairs and keys; prior data remains. Record starting and ending transaction counts and use a newly created disposable database for controlled comparisons. Do not truncate ledger history to reset a real database. Run exclusively; outside activity can invalidate observations.

## Workloads

| Workload | Workers | Requests | Expected new commits | Success responses | Rejections | Terminal keys |
|---|---:|---:|---:|---:|---:|---:|
| Disjoint pairs | 1 | N | N | N | 0 | N |
| Disjoint pairs | 4 | N | N | N | 0 | N |
| Hot source | 4 | N | N/2 | N/2 | N/2 | N |
| Identical key | 4 | N | 1 | N | 0 | 1 |

Disjoint runs use four independent pairs with N/4 transfers each; four workers share no accounts. Hot source uses one pair with balance sufficient for half the spends. Identical key has just enough for one transfer; all responses must be equal in every immutable result field (Java record equality). The harness checks distinct receipt IDs, exact source/destination balances, unchanged reserve, terminal key counts, one pending event for each new commit and an independent reconciliation snapshot. Hot-source outcomes are replayed outside the timed interval to establish durable rejection and success. Actual results, not the expected values alone, determine pass/fail.

## Measurement

Each worker sends one request at a time (closed loop); startup, setup funding, warm-up, validation, outbox delivery and hot-source replay verification are excluded. Worker start is synchronized. Elapsed wall time includes releasing the start gate and collecting results. Call durations use monotonic nanoTime from just before the proxied call until return; no submission queue is included. P50/P95/P99 use nearest rank over all measured outcomes, including rejections and replays. Requests/s = completed calls / elapsed time; unique commits/s = verified new financial transactions / elapsed time. Do not label replay requests/s as TPS. All errors fail the run instead of being silently excluded.

Trials run in a fixed order (disjoint 1, disjoint 4, hot source, identical key); cache and history effects are not eliminated. The JSON records individual trials, not a best-run headline. With a small N, P99 is noisy; this is a bounded correctness/performance characterization, not a saturation test, open-loop capacity model or external latency SLA. Use identical hardware, JVM, database server, data size, pool configuration and options for meaningful comparisons. On a low-memory laptop, keep defaults or use the quick run. Phase 6 does not imply real-money suitability or production deployment approval.

See [security review](SECURITY_REVIEW.md), [test report](TEST_REPORT.md), and the checked-in sandbox measurement evidence for context.
