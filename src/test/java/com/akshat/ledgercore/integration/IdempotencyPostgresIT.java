package com.akshat.ledgercore.integration;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.akshat.ledgercore.account.AccountNotFoundException;
import com.akshat.ledgercore.account.AccountService;
import com.akshat.ledgercore.ledger.FundingService;
import com.akshat.ledgercore.ledger.IdempotencyConflictException;
import com.akshat.ledgercore.ledger.IdempotentLedgerService;
import com.akshat.ledgercore.ledger.IdempotentResult;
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
class IdempotencyPostgresIT {
    @Autowired AccountService accounts;
    @Autowired FundingService funding;
    @Autowired IdempotentLedgerService keyed;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void fundingReplayReturnsIdenticalReceiptWithoutAnotherCredit() {
        UUID destination = user(), actor = UUID.randomUUID();
        long reserve = reserve();
        var first = posted(keyed.fund("fund-1", destination, actor, "INR", 100));
        assertEquals(first, keyed.fund("fund-1", destination, actor, "INR", 100));
        assertEquals(100, balance(destination));
        assertEquals(reserve + 100, reserve());
        assertEquals(1, transactionCount(actor));
        assertEquals(1, claimCount(actor));
        assertEquals(2, count("SELECT count(*) FROM posting WHERE journal_id=?", first.journalId()));
        assertEquals(1, count("SELECT count(*) FROM idempotency_record WHERE transaction_id=? AND status='SUCCEEDED'", first.transactionId()));
        assertConsistent();
    }

    @Test
    void transferReplayIsImmutableEvenAfterLaterBalanceChanges() {
        UUID source = funded(500), destination = user(), actor = UUID.randomUUID();
        var first = posted(keyed.transfer("t1", source, destination, actor, "INR", 125));
        funding.fund(destination, UUID.randomUUID(), "INR", 50);
        assertEquals(first, keyed.transfer("t1", source, destination, actor, "INR", 125));
        assertEquals(375, balance(source));
        assertEquals(175, balance(destination));
        assertEquals(1, transactionCount(actor));
        assertConsistent();
    }

    @Test
    void amountAndAccountConflictsDoNotChangeOriginalOutcome() {
        UUID source = funded(500), destination = user(), other = funded(500), actor = UUID.randomUUID();
        var first = keyed.transfer("t", source, destination, actor, "INR", 100);
        assertThrows(IdempotencyConflictException.class, () -> keyed.transfer("t", source, destination, actor, "INR", 101));
        assertThrows(IdempotencyConflictException.class, () -> keyed.transfer("t", source, other, actor, "INR", 100));
        assertThrows(IdempotencyConflictException.class, () -> keyed.transfer("t", other, destination, actor, "INR", 100));
        assertEquals(first, keyed.transfer("t", source, destination, actor, "INR", 100));
        assertEquals(400, balance(source));
        assertEquals(100, balance(destination));
        assertEquals(500, balance(other));
        assertEquals(1, transactionCount(actor));
        assertConsistent();
    }

    @Test
    void sameKeyIsIndependentByActorAndOperationAndCase() {
        UUID source = funded(500), destination = user(), a = UUID.randomUUID(), b = UUID.randomUUID();
        var fundingA = posted(keyed.fund("K", destination, a, "INR", 100));
        var fundingB = posted(keyed.fund("K", destination, b, "INR", 100));
        var transferA = posted(keyed.transfer("K", source, destination, a, "INR", 100));
        var caseVariant = posted(keyed.fund("k", destination, a, "INR", 100));
        assertEquals(4, java.util.Set.of(fundingA.transactionId(), fundingB.transactionId(),
                transferA.transactionId(), caseVariant.transactionId()).size());
        assertEquals(400, balance(destination));
        assertEquals(400, balance(source));
        assertEquals(3, claimCount(a));
        assertEquals(1, claimCount(b));
        assertConsistent();
    }

    @Test
    void insufficientFundsIsDurableEvenAfterFundingAndNewKeyCanSucceed() {
        UUID source = funded(50), destination = user(), actor = UUID.randomUUID();
        int journalCount = count("SELECT count(*) FROM journal");
        int postingCount = count("SELECT count(*) FROM posting");
        var rejected = new IdempotentResult.Rejected(IdempotentResult.Reason.INSUFFICIENT_FUNDS);
        assertEquals(rejected, keyed.transfer("reject", source, destination, actor, "INR", 100));
        assertEquals(1, claimCount(actor));
        assertEquals(0, transactionCount(actor));
        assertEquals(journalCount, count("SELECT count(*) FROM journal"));
        assertEquals(postingCount, count("SELECT count(*) FROM posting"));
        assertEquals(50, balance(source));
        assertEquals(0, balance(destination));
        funding.fund(source, UUID.randomUUID(), "INR", 100);
        assertEquals(rejected, keyed.transfer("reject", source, destination, actor, "INR", 100));
        assertThrows(IdempotencyConflictException.class, () -> keyed.transfer("reject", source, destination, actor, "INR", 50));
        posted(keyed.transfer("new", source, destination, actor, "INR", 100));
        assertEquals(50, balance(source));
        assertEquals(100, balance(destination));
        assertEquals(2, claimCount(actor));
        assertEquals(1, transactionCount(actor));
        assertConsistent();
    }

    @Test
    void validationFailuresNeverReserveAKey() {
        UUID source = funded(100), destination = user(), actor = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> keyed.transfer("bad key", source, destination, actor, "INR", 1));
        assertThrows(IllegalArgumentException.class, () -> keyed.transfer("same", source, source, actor, "INR", 1));
        assertThrows(IllegalArgumentException.class, () -> keyed.transfer("same", source, destination, actor, "USD", 1));
        assertThrows(IllegalArgumentException.class, () -> keyed.transfer("same", source, destination, actor, "INR", 0));
        assertThrows(AccountNotFoundException.class, () -> keyed.transfer("same", source, UUID.randomUUID(), actor, "INR", 1));
        assertEquals(0, claimCount(actor));
        posted(keyed.transfer("same", source, destination, actor, "INR", 1));
        assertEquals(1, claimCount(actor));
        assertConsistent();
    }

    @Test
    void unexpectedConstraintFailureRollsBackClaimAndSameKeyCanRetry() {
        UUID source = funded(100), destination = user(), actor = UUID.randomUUID();
        var failure = assertThrows(RuntimeException.class, () -> transaction().executeWithoutResult(status -> {
            jdbc.execute("SET CONSTRAINTS journal_requires_seal IMMEDIATE");
            keyed.transfer("retry", source, destination, actor, "INR", 50);
        }));
        assertSqlState("23514", failure);
        assertEquals(0, claimCount(actor));
        assertEquals(0, transactionCount(actor));
        assertEquals(100, balance(source));
        assertEquals(0, balance(destination));
        posted(keyed.transfer("retry", source, destination, actor, "INR", 50));
        assertEquals(1, claimCount(actor));
        assertConsistent();
    }

    @Test
    void callerRollbackRemovesBothSuccessAndRejectionClaims() {
        UUID source = funded(100), destination = user(), actor = UUID.randomUUID();
        transaction().executeWithoutResult(status -> {
            posted(keyed.transfer("success", source, destination, actor, "INR", 75));
            assertEquals(new IdempotentResult.Rejected(IdempotentResult.Reason.INSUFFICIENT_FUNDS),
                    keyed.transfer("reject", source, destination, actor, "INR", 50));
            assertEquals(2, claimCount(actor));
            status.setRollbackOnly();
        });
        assertEquals(0, claimCount(actor));
        assertEquals(0, transactionCount(actor));
        assertEquals(100, balance(source));
        assertEquals(0, balance(destination));
        posted(keyed.transfer("reject", source, destination, actor, "INR", 50));
        assertConsistent();
    }

    @Test
    void deferredCommitFailureRollsBackCompletedClaimAndLedger() {
        UUID source = funded(100), destination = user(), actor = UUID.randomUUID();
        var failure = assertThrows(RuntimeException.class, () -> transaction().executeWithoutResult(status -> {
            posted(keyed.transfer("commit-fail", source, destination, actor, "INR", 40));
            jdbc.update("""
                    INSERT INTO financial_transaction(id,kind,currency_code,amount_minor,source_account_id,destination_account_id,actor_id)
                    VALUES (?,'TRANSFER','INR',1,?,?,?)
                    """, UUID.randomUUID(), source, destination, actor);
        }));
        assertSqlState("23514", failure);
        assertEquals(0, claimCount(actor));
        assertEquals(0, transactionCount(actor));
        assertEquals(100, balance(source));
        assertEquals(0, balance(destination));
        posted(keyed.transfer("commit-fail", source, destination, actor, "INR", 40));
        assertConsistent();
    }

    @Test
    void simultaneousRejectedRequestsShareOneDurableOutcome() throws Exception {
        UUID source = funded(5), destination = user(), actor = UUID.randomUUID();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<IdempotentResult> request = () -> {
                assertTrue(start.await(60, TimeUnit.SECONDS));
                return keyed.transfer("reject-race", source, destination, actor, "INR", 10);
            };
            var first = executor.submit(request);
            var second = executor.submit(request);
            start.countDown();
            var rejection = new IdempotentResult.Rejected(IdempotentResult.Reason.INSUFFICIENT_FUNDS);
            assertEquals(rejection, first.get(60, TimeUnit.SECONDS));
            assertEquals(rejection, second.get(60, TimeUnit.SECONDS));
        }
        assertEquals(1, claimCount(actor));
        assertEquals(0, transactionCount(actor));
        assertEquals(5, balance(source));
        assertEquals(0, balance(destination));
        assertConsistent();
    }

    @Test
    void concurrentIdenticalRequestsPostExactlyOnce() throws Exception {
        UUID source = funded(500), destination = user(), actor = UUID.randomUUID();
        var ready = new CountDownLatch(8);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(8)) {
            var futures = new ArrayList<Future<IdempotentResult>>();
            for (int i = 0; i < 8; i++) futures.add(executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(60, TimeUnit.SECONDS));
                return keyed.transfer("duplicate", source, destination, actor, "INR", 100);
            }));
            assertTrue(ready.await(60, TimeUnit.SECONDS));
            start.countDown();
            var first = posted(futures.getFirst().get(60, TimeUnit.SECONDS));
            for (var future : futures) assertEquals(first, future.get(60, TimeUnit.SECONDS));
        }
        assertEquals(1, claimCount(actor));
        assertEquals(1, transactionCount(actor));
        assertEquals(400, balance(source));
        assertEquals(100, balance(destination));
        assertConsistent();
    }

    @Test
    void concurrentDifferentPayloadsSharingKeyHaveOneWinner() throws Exception {
        UUID source = funded(500), destination = user(), actor = UUID.randomUUID();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> competing(start, source, destination, actor, 100));
            var second = executor.submit(() -> competing(start, source, destination, actor, 200));
            start.countDown();
            long accepted = first.get(60, TimeUnit.SECONDS) + second.get(60, TimeUnit.SECONDS);
            assertTrue(accepted == 100 || accepted == 200);
            assertEquals(500 - accepted, balance(source));
            assertEquals(accepted, balance(destination));
        }
        assertEquals(1, transactionCount(actor));
        assertEquals(1, claimCount(actor));
        assertConsistent();
    }

    private long competing(CountDownLatch start, UUID source, UUID destination, UUID actor, long amount) throws Exception {
        assertTrue(start.await(60, TimeUnit.SECONDS));
        try {
            posted(keyed.transfer("race", source, destination, actor, "INR", amount));
            return amount;
        } catch (IdempotencyConflictException expected) { return 0; }
    }

    @Test
    void competingClaimWaitsForRollbackAndThenBecomesOwner() throws Exception {
        UUID source = funded(100), destination = user(), actor = UUID.randomUUID();
        var workerPid = new java.util.concurrent.CompletableFuture<Integer>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var worker = transaction().execute(status -> {
                posted(keyed.transfer("handover", source, destination, actor, "INR", 70));
                var future = executor.submit(() -> transaction().execute(other -> {
                    workerPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    return keyed.transfer("handover", source, destination, actor, "INR", 40);
                }));
                try {
                    int pid = workerPid.get(30, TimeUnit.SECONDS);
                    int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                    boolean blocked = false;
                    while (System.nanoTime() < deadline) {
                        blocked = Boolean.TRUE.equals(jdbc.queryForObject(
                                "SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class, blocker, pid));
                        if (blocked || future.isDone()) break;
                        Thread.sleep(20);
                    }
                    assertTrue(blocked, "second claim must await the uncommitted unique key");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(ex);
                } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ex) {
                    throw new AssertionError(ex);
                }
                status.setRollbackOnly();
                return future;
            });
            assertNotNull(worker);
            assertEquals(40, posted(worker.get(60, TimeUnit.SECONDS)).amountMinor());
        }
        assertEquals(1, transactionCount(actor));
        assertEquals(1, claimCount(actor));
        assertEquals(60, balance(source));
        assertEquals(40, balance(destination));
        assertConsistent();
    }

    @Test
    void pendingClaimCannotCommitAndCanBeReused() {
        UUID actor = UUID.randomUUID(), destination = user();
        assertSqlState("23514", assertThrows(RuntimeException.class, () ->
                transaction().executeWithoutResult(status -> insertClaim(actor, "FUND", "pending", new byte[32]))));
        assertEquals(0, claimCount(actor));
        posted(keyed.fund("pending", destination, actor, "INR", 1));
    }

    @Test
    void successCannotLinkWrongPayloadOrReuseExistingTransaction() {
        UUID actor = UUID.randomUUID(), destination = user();
        var original = posted(keyed.fund("original", destination, actor, "INR", 10));
        assertSqlState("23514", assertThrows(RuntimeException.class, () -> transaction().executeWithoutResult(status -> {
            insertClaim(actor, "FUND", "wrong", new byte[32]);
            jdbc.update("UPDATE idempotency_record SET status='SUCCEEDED',transaction_id=? WHERE actor_id=? AND request_key='wrong'",
                    original.transactionId(), actor);
        })));
        byte[] hash = jdbc.queryForObject("SELECT request_hash FROM idempotency_record WHERE actor_id=? AND request_key='original'",
                byte[].class, actor);
        assertSqlState("23505", assertThrows(RuntimeException.class, () -> transaction().executeWithoutResult(status -> {
            insertClaim(actor, "FUND", "duplicate", hash);
            jdbc.update("UPDATE idempotency_record SET status='SUCCEEDED',transaction_id=? WHERE actor_id=? AND request_key='duplicate'",
                    original.transactionId(), actor);
        })));
        assertEquals(1, claimCount(actor));
        assertEquals(1, transactionCount(actor));
    }

    @Test
    void terminalOutcomeCannotBeRewritten() {
        UUID actor = UUID.randomUUID(), destination = user();
        var first = keyed.fund("immutable", destination, actor, "INR", 10);
        assertSqlState("23514", assertThrows(RuntimeException.class, () ->
                jdbc.update("UPDATE idempotency_record SET status='REJECTED',transaction_id=NULL,rejection_code='BALANCE_LIMIT' WHERE actor_id=?", actor)));
        assertEquals(first, keyed.fund("immutable", destination, actor, "INR", 10));
        assertEquals(1, claimCount(actor));
    }

    @Test
    void balanceCapRejectionUsesSavepointWithoutPersistingTestSaturation() {
        UUID actor = UUID.randomUUID(), destination = user();
        long before = reserve();
        // Fill the remaining reserve in bounded valid FUND journals inside
        // a rollback-only transaction. Never leave the test database saturated.
        transaction().executeWithoutResult(status -> {
            jdbc.execute("""
                    DO $$ DECLARE
                        reserve_id UUID; receiver UUID := gen_random_uuid(); tx UUID; j UUID;
                        remaining BIGINT; amount BIGINT;
                    BEGIN
                        SELECT a.id,1000000000000000-b.normal_balance_minor INTO STRICT reserve_id,remaining
                            FROM account a JOIN account_balance b ON b.account_id=a.id WHERE a.account_type='SYSTEM_RESERVE';
                        INSERT INTO account(id,currency_code,account_type,owner_id)
                            VALUES (receiver,'INR','USER_LIABILITY',gen_random_uuid());
                        WHILE remaining > 0 LOOP
                            amount := LEAST(remaining,1000000000000);
                            tx := gen_random_uuid(); j := gen_random_uuid();
                            INSERT INTO financial_transaction(id,kind,currency_code,amount_minor,source_account_id,destination_account_id,actor_id)
                                VALUES(tx,'FUND','INR',amount,reserve_id,receiver,gen_random_uuid());
                            INSERT INTO journal(id,transaction_id,currency_code) VALUES(j,tx,'INR');
                            INSERT INTO posting(id,journal_id,account_id,currency_code,direction,amount_minor)
                                VALUES(gen_random_uuid(),j,reserve_id,'INR','DEBIT',amount),
                                      (gen_random_uuid(),j,receiver,'INR','CREDIT',amount);
                            UPDATE journal SET state='POSTED' WHERE id=j;
                            remaining := remaining - amount;
                        END LOOP;
                    END $$;
                    """);
            assertEquals(1_000_000_000_000_000L, reserve());
            var rejection = new IdempotentResult.Rejected(IdempotentResult.Reason.BALANCE_LIMIT);
            assertEquals(rejection, keyed.fund("cap", destination, actor, "INR", 1));
            assertEquals(rejection, keyed.fund("cap", destination, actor, "INR", 1));
            assertEquals(1, claimCount(actor));
            assertEquals(0, transactionCount(actor));
            assertEquals(0, balance(destination));
            status.setRollbackOnly();
        });
        assertEquals(before, reserve());
        assertEquals(0, claimCount(actor));
        assertConsistent();
    }

    @Test
    void restartReplayUsesPreviouslyCommittedReceiptFromDatabase() {
        // Fixed namespace in disposable test DB: the first JVM creates a
        // receipt, subsequent independently started JVMs replay that same row.
        UUID actor = UUID.fromString("ef9f0acd-8011-4f0d-0ac7-b7774ec74f4e");
        String key = "phase2b-restart-proof";
        var existing = jdbc.query("""
                SELECT tx.destination_account_id,tx.id FROM idempotency_record r
                JOIN financial_transaction tx ON tx.id=r.transaction_id
                WHERE r.actor_id=? AND r.operation='FUND' AND r.request_key=?
                """, (rs, n) -> java.util.List.of(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)), actor, key);
        UUID destination = existing.isEmpty() ? user() : existing.getFirst().getFirst();
        long before = balance(destination);
        var result = posted(keyed.fund(key, destination, actor, "INR", 19));
        assertEquals(result, keyed.fund(key, destination, actor, "INR", 19));
        if (existing.isEmpty()) {
            assertEquals(before + 19, balance(destination));
            System.out.println("Restart evidence: created durable receipt");
        } else {
            assertEquals(existing.getFirst().get(1), result.transactionId());
            assertEquals(before, balance(destination));
            System.out.println("Restart evidence: replayed prior JVM receipt without another credit");
        }
        assertEquals(1, transactionCount(actor));
        assertEquals(1, claimCount(actor));
        assertConsistent();
    }

    private void insertClaim(UUID actor, String operation, String key, byte[] hash) {
        jdbc.update("INSERT INTO idempotency_record(actor_id,operation,request_key,request_hash) VALUES (?,?,?,?)",
                actor, operation, key, hash);
    }
    private IdempotentResult.Posted posted(IdempotentResult result) { return assertInstanceOf(IdempotentResult.Posted.class, result); }
    private UUID user() { return accounts.createUserAccount(UUID.randomUUID()).accountId(); }
    private UUID funded(long amount) {
        UUID account = user();
        funding.fund(account, UUID.randomUUID(), "INR", amount);
        return account;
    }
    private long reserve() { return accounts.getSystemReserve("INR").normalBalanceMinor(); }
    private long balance(UUID id) { return accounts.getAccount(id).normalBalanceMinor(); }
    private int count(String sql, Object... args) { return jdbc.queryForObject(sql, Integer.class, args); }
    private int claimCount(UUID actor) { return count("SELECT count(*) FROM idempotency_record WHERE actor_id=?", actor); }
    private int transactionCount(UUID actor) { return count("SELECT count(*) FROM financial_transaction WHERE actor_id=?", actor); }
    private TransactionTemplate transaction() { return new TransactionTemplate(transactions); }
    private static void assertSqlState(String expected, Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && expected.equals(sql.getSQLState())) return;
        }
        fail("Expected SQLSTATE " + expected, error);
    }
    private void assertConsistent() {
        assertEquals(0, count("""
                SELECT count(*) FROM ledger_derived_balance d FULL JOIN account_balance b USING(account_id)
                WHERE d.account_id IS NULL OR b.account_id IS NULL
                   OR d.currency_code <> b.currency_code OR d.normal_balance_minor <> b.normal_balance_minor
                """));
        assertEquals(0, count("""
                SELECT count(*) FROM account_balance b JOIN account a ON a.id=b.account_id
                WHERE a.account_type='SYSTEM_RESERVE' AND b.normal_balance_minor <>
                    (SELECT COALESCE(sum(ub.normal_balance_minor),0) FROM account_balance ub
                        JOIN account ua ON ua.id=ub.account_id WHERE ua.account_type='USER_LIABILITY')
                """));
    }
}
