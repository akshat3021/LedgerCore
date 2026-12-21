package com.akshat.ledgercore.integration;

import com.akshat.ledgercore.account.AccountService;
import com.akshat.ledgercore.ledger.IdempotentLedgerService;
import com.akshat.ledgercore.ledger.IdempotentResult;
import com.akshat.ledgercore.reconciliation.ReconciliationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in Failsafe target: -Dit.test=LedgerBenchmark. Deliberately outside the
 * default *IT suite. Uses real committed Spring JDBC calls, not HTTP or mocks.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class LedgerBenchmark {
    @Autowired AccountService accounts;
    @Autowired IdempotentLedgerService keyed;
    @Autowired ReconciliationService reconciliation;
    @Autowired JdbcTemplate jdbc;
    @Autowired HikariDataSource pool;

    private static final long AMOUNT = 10;
    private static final Path REPORT = Path.of("target", "ledger-benchmark.json");

    record Pair(UUID source, UUID destination) {}
    record Batch(IdempotentResult[] outcomes, BenchmarkMetrics metrics) {}
    record Run(String scenario, int trial, int workers, int requests, long newCommits,
               long successfulResponses, long rejectedResponses, long replayResponses,
               long terminalClaims, long outboxEvents, long accountsChecked,
               long transactionsChecked, BenchmarkMetrics timing) {}

    @Test
    void measuredWorkloadsPreserveAccounting() throws Exception {
        Files.deleteIfExists(REPORT);
        assertTrue(Boolean.getBoolean("ledger.benchmark"), "Explicitly enable ledger.benchmark");
        int requests = bounded("ledger.benchmark.requests", 256, 32, 2048);
        int trials = bounded("ledger.benchmark.trials", 2, 1, 3);
        assertEquals(0, requests % 8, "Request count must be divisible by eight");
        assertEquals(4, pool.getMaximumPoolSize(), "Keep the four-connection pool fixed");
        assertClean();
        long before = count("SELECT count(*) FROM financial_transaction");
        // Untimed warm-up, with the same verification as measured workloads.
        disjoint("warmup", 0, 4, 64);
        var runs = new ArrayList<Run>();
        for (int trial = 1; trial <= trials; trial++) {
            runs.add(disjoint("disjoint", trial, 1, requests));
            runs.add(disjoint("disjoint", trial, 4, requests));
            runs.add(hotSource(trial, requests));
            runs.add(replay(trial, requests));
        }
        var output = new LinkedHashMap<String, Object>();
        output.put("recordedAt", Instant.now().toString());
        output.put("java", System.getProperty("java.version"));
        output.put("os", System.getProperty("os.name") + " " + System.getProperty("os.arch"));
        output.put("availableProcessors", Runtime.getRuntime().availableProcessors());
        output.put("postgres", jdbc.queryForObject("SHOW server_version", String.class));
        output.put("poolSize", pool.getMaximumPoolSize());
        output.put("outboxWorkerEnabled", false);
        output.put("startingTransactions", before);
        output.put("endingTransactions", count("SELECT count(*) FROM financial_transaction"));
        output.put("warmupRequests", 64);
        output.put("runs", runs);
        String json = new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(output);
        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, json + System.lineSeparator());
        System.out.println("LEDGER BENCHMARK VERIFIED: " + REPORT);
        System.out.println(json);
    }

    private Run disjoint(String name, int trial, int workers, int n) throws Exception {
        UUID actor = UUID.randomUUID();
        var pairs = new Pair[4];
        long each = n / pairs.length * AMOUNT;
        for (int i=0;i<pairs.length;i++) pairs[i]=fundedPair(actor, each);
        long reserve = reserve();
        var batch = measure(workers, n, n, i -> transfer(actor, pairs[i % pairs.length], "distinct-"+i));
        for (var outcome : batch.outcomes) assertInstanceOf(IdempotentResult.Posted.class, outcome);
        for (Pair pair : pairs) assertBalances(pair, 0, each);
        return verify(name, trial, workers, n, actor, batch, n, n, 0, n, reserve);
    }

    private Run hotSource(int trial, int n) throws Exception {
        UUID actor = UUID.randomUUID();
        Pair pair = fundedPair(actor, n / 2 * AMOUNT);
        long reserve = reserve();
        var batch = measure(4,n,n/2,i -> transfer(actor,pair,"spend-"+i));
        long accepted = Arrays.stream(batch.outcomes).filter(IdempotentResult.Posted.class::isInstance).count();
        assertEquals(n/2, accepted);
        var rejection = new IdempotentResult.Rejected(IdempotentResult.Reason.INSUFFICIENT_FUNDS);
        assertEquals(n/2,Arrays.stream(batch.outcomes).filter(rejection::equals).count());
        assertBalances(pair,0,n/2*AMOUNT);
        // Outside the measurement, prove terminal rejections and successes replay unchanged.
        for (int i=0;i<n;i++) assertEquals(batch.outcomes[i],transfer(actor,pair,"spend-"+i));
        return verify("hot-source",trial,4,n,actor,batch,n/2,n/2,n/2,n,reserve);
    }

    private Run replay(int trial, int n) throws Exception {
        UUID actor = UUID.randomUUID();
        Pair pair = fundedPair(actor,AMOUNT);
        long reserve = reserve();
        var batch = measure(4,n,1,i -> transfer(actor,pair,"same-key"));
        var first = assertInstanceOf(IdempotentResult.Posted.class,batch.outcomes[0]);
        assertTrue(Arrays.stream(batch.outcomes).allMatch(first::equals));
        assertBalances(pair,0,AMOUNT);
        return verify("identical-key",trial,4,n,actor,batch,1,n,0,1,reserve);
    }

    private Run verify(String scenario,int trial,int workers,int n,UUID actor,Batch batch,
                       long commits,long accepted,long rejected,long claims,long reserve) {
        assertEquals(commits,count("SELECT count(*) FROM financial_transaction WHERE actor_id=?",actor));
        assertEquals(claims,count("SELECT count(*) FROM idempotency_record WHERE actor_id=? AND status IN ('SUCCEEDED','REJECTED')",actor));
        assertEquals(commits,count("SELECT count(*) FROM idempotency_record WHERE actor_id=? AND status='SUCCEEDED'",actor));
        assertEquals(claims-commits,count("SELECT count(*) FROM idempotency_record WHERE actor_id=? AND status='REJECTED'",actor));
        long events=count("""
                SELECT count(*) FROM outbox_event e JOIN financial_transaction t ON t.id=e.event_id
                WHERE t.actor_id=? AND e.state='PENDING' AND e.attempts=0
                """,actor);
        assertEquals(commits,events);
        assertEquals(commits,Arrays.stream(batch.outcomes).filter(IdempotentResult.Posted.class::isInstance)
                .map(r->((IdempotentResult.Posted)r).transactionId()).distinct().count());
        assertEquals(reserve,reserve());
        var report=reconciliation.reconcile();
        assertTrue(report.consistent(),report.discrepancies().toString());
        return new Run(scenario,trial,workers,n,commits,accepted,rejected,accepted-commits,
                claims,events,report.accountsChecked(),report.transactionsChecked(),batch.metrics);
    }

    // Fixed worker count and one outstanding call per worker. The gate ensures
    // the workload timer starts only after every worker is ready.
    private static Batch measure(int workers,int n,long expectedCommits,IntFunction<IdempotentResult> operation) throws Exception {
        var ready=new CountDownLatch(workers);
        var start=new CountDownLatch(1);
        var outcomes=new IdempotentResult[n];
        var nanos=new long[n];
        var executor=Executors.newFixedThreadPool(workers);
        List<Future<?>> futures=new ArrayList<>();
        try {
            for (int w=0;w<workers;w++) {
                int worker=w;
                futures.add(executor.submit(()->{
                    ready.countDown();
                    assertTrue(start.await(30,TimeUnit.SECONDS));
                    for (int i=worker;i<n;i+=workers) {
                        long begin=System.nanoTime();
                        outcomes[i]=operation.apply(i);
                        nanos[i]=System.nanoTime()-begin;
                    }
                    return null;
                }));
            }
            assertTrue(ready.await(30,TimeUnit.SECONDS));
            long begin=System.nanoTime();
            start.countDown();
            for (var future:futures) future.get(180,TimeUnit.SECONDS);
            long elapsed=System.nanoTime()-begin;
            return new Batch(outcomes,BenchmarkMetrics.calculate(nanos,elapsed,expectedCommits));
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(30,TimeUnit.SECONDS));
        }
    }

    private Pair fundedPair(UUID owner,long minor) {
        UUID source=accounts.createUserAccount(owner).accountId(), destination=accounts.createUserAccount(owner).accountId();
        assertInstanceOf(IdempotentResult.Posted.class,keyed.fund("seed",source,UUID.randomUUID(),"INR",minor));
        return new Pair(source,destination);
    }
    private IdempotentResult transfer(UUID actor,Pair pair,String key) {
        return keyed.transfer(key,pair.source,pair.destination,actor,"INR",AMOUNT);
    }
    private void assertBalances(Pair pair,long source,long destination) {
        assertEquals(source,accounts.getAccount(pair.source).normalBalanceMinor());
        assertEquals(destination,accounts.getAccount(pair.destination).normalBalanceMinor());
    }
    private long reserve() {return accounts.getSystemReserve("INR").normalBalanceMinor();}
    private long count(String sql,Object... args) {return jdbc.queryForObject(sql,Long.class,args);}
    private void assertClean() {
        var report=reconciliation.reconcile();
        assertTrue(report.consistent(),report.discrepancies().toString());
    }
    private static int bounded(String property,int fallback,int min,int max) {
        int value=Integer.parseInt(System.getProperty(property,Integer.toString(fallback)));
        if (value<min || value>max) throw new IllegalArgumentException(property+" out of bounds");
        return value;
    }
}
