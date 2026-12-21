package com.akshat.ledgercore.integration;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import com.akshat.ledgercore.account.AccountService;
import com.akshat.ledgercore.ledger.IdempotentLedgerService;
import com.akshat.ledgercore.ledger.IdempotentResult;
import com.akshat.ledgercore.reconciliation.ReconciliationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class ReliabilityPostgresIT {
    @Autowired AccountService accounts;
    @Autowired IdempotentLedgerService keyed;
    @Autowired ReconciliationService reconciliation;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void oneHundredCompetingSpendsProduceExactlyFiftyPostsAndFiftyRejections() throws Exception {
        UUID source=user(), destination=user(), actor=UUID.randomUUID();
        posted(keyed.fund("fund",source,UUID.randomUUID(),"INR",500));
        long reserve=accounts.getSystemReserve("INR").normalBalanceMinor();
        var results=burst(i -> keyed.transfer("spend-"+i,source,destination,actor,"INR",10));
        assertEquals(50,results.stream().filter(IdempotentResult.Posted.class::isInstance).count());
        assertEquals(50,results.stream().filter(new IdempotentResult.Rejected(IdempotentResult.Reason.INSUFFICIENT_FUNDS)::equals).count());
        assertEquals(100,count("SELECT count(*) FROM idempotency_record WHERE actor_id=?",actor));
        assertEquals(50,count("SELECT count(*) FROM financial_transaction WHERE actor_id=?",actor));
        assertEquals(0,balance(source));
        assertEquals(500,balance(destination));
        assertEquals(reserve,accounts.getSystemReserve("INR").normalBalanceMinor());
        assertEquals(results,burst(i -> keyed.transfer("spend-"+i,source,destination,actor,"INR",10)));
        assertEquals(50,count("SELECT count(*) FROM financial_transaction WHERE actor_id=?",actor));
        assertClean();
    }

    @Test
    void oneHundredIdenticalRequestsShareOneReceipt() throws Exception {
        UUID source=user(), destination=user(), actor=UUID.randomUUID();
        posted(keyed.fund("fund",source,UUID.randomUUID(),"INR",100));
        var results=burst(i -> keyed.transfer("same",source,destination,actor,"INR",100));
        var first=posted(results.getFirst());
        assertTrue(results.stream().allMatch(first::equals));
        assertEquals(1,count("SELECT count(*) FROM idempotency_record WHERE actor_id=?",actor));
        assertEquals(1,count("SELECT count(*) FROM financial_transaction WHERE actor_id=?",actor));
        assertEquals(0,balance(source));
        assertEquals(100,balance(destination));
        assertClean();
    }

    @Test
    void actualLockTimeoutIsInfrastructureFailureAndSameKeyCanRetry() throws Exception {
        UUID source=user(), destination=user(), actor=UUID.randomUUID();
        posted(keyed.fund("fund",source,UUID.randomUUID(),"INR",100));
        UUID temporary=user();
        var tx=new TransactionTemplate(transactions);
        try (var executor=Executors.newSingleThreadExecutor()) {
            tx.executeWithoutResult(status -> {
                posted(keyed.transfer("hold",source,temporary,UUID.randomUUID(),"INR",1));
                var blocked=executor.submit(() -> assertThrows(RuntimeException.class,() -> tx.executeWithoutResult(other -> {
                    jdbc.execute("SET LOCAL lock_timeout='250ms'");
                    keyed.transfer("retry",source,destination,actor,"INR",50);
                })));
                try {
                    RuntimeException failure=blocked.get(30,TimeUnit.SECONDS);
                    assertSqlState("55P03",failure);
                } catch (Exception e) { throw new AssertionError(e); }
                assertEquals(0,count("SELECT count(*) FROM idempotency_record WHERE actor_id=?",actor));
                assertEquals(0,count("SELECT count(*) FROM financial_transaction WHERE actor_id=?",actor));
                assertEquals(99,balance(source));
                assertEquals(0,balance(destination));
                status.setRollbackOnly();
            });
        }
        assertEquals(100,balance(source));
        assertEquals(0,balance(temporary));
        posted(keyed.transfer("retry",source,destination,actor,"INR",50));
        assertEquals(50,balance(source));
        assertEquals(50,balance(destination));
        assertClean();
    }

    // 100 submitted requests; four workers and the configured four-connection
    // pool bound resource usage. Correctness workload, not a throughput test.
    private static List<IdempotentResult> burst(IntFunction<IdempotentResult> request) throws Exception {
        var start=new CountDownLatch(1);
        try (var executor=Executors.newFixedThreadPool(4)) {
            var futures=new ArrayList<Future<IdempotentResult>>();
            for (int i=0;i<100;i++) {
                int index=i;
                futures.add(executor.submit(() -> {
                    assertTrue(start.await(30,TimeUnit.SECONDS));
                    return request.apply(index);
                }));
            }
            start.countDown();
            var results=new ArrayList<IdempotentResult>();
            for (var future:futures) results.add(future.get(60,TimeUnit.SECONDS));
            return results;
        }
    }

    private UUID user() { return accounts.createUserAccount(UUID.randomUUID()).accountId(); }
    private long balance(UUID id) { return accounts.getAccount(id).normalBalanceMinor(); }
    private long count(String sql,Object... args) { return jdbc.queryForObject(sql,Long.class,args); }
    private static IdempotentResult.Posted posted(IdempotentResult result) {
        return assertInstanceOf(IdempotentResult.Posted.class,result);
    }
    private void assertClean() {
        var report=reconciliation.reconcile();
        assertTrue(report.consistent(),report.discrepancies().toString());
    }
    private static void assertSqlState(String expected,Throwable failure) {
        for (Throwable cause=failure;cause!=null;cause=cause.getCause()) {
            if (cause instanceof SQLException sql && expected.equals(sql.getSQLState())) return;
        }
        fail("Expected SQLSTATE "+expected,failure);
    }
}
