# Benchmark plan

No benchmark has been run. No throughput or latency claim is justified at Phase 0.

After correctness is verified, use a reproducible seeded PostgreSQL database, deterministic workload generator with configurable concurrency, fixed operation amounts, mix of independent accounts and contention, and deliberate duplicate idempotency keys where applicable. Record hardware, OS, Java, PostgreSQL, pool, client concurrency, dataset and run duration. Separate warmup from measurements. Measure attempts, successes per second, business rejections, infrastructure errors, latency p50/p95/p99, CPU/RAM if available, contention, replay behavior. After each run, reconcile all journals and balances and verify successes, rejected attempts and conserved user balances. Run 1/4/16/100 clients separately on suitable infrastructure, with a lower resource profile for the owner laptop. Publish raw measurement artifacts and limitations; no production-capacity inference.
