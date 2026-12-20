package com.akshat.ledgercore.integration;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.akshat.ledgercore.account.AccountNotFoundException;
import com.akshat.ledgercore.account.AccountService;
import com.akshat.ledgercore.ledger.FundingService;
import com.akshat.ledgercore.ledger.InsufficientFundsException;
import com.akshat.ledgercore.ledger.MonetaryPolicy;
import com.akshat.ledgercore.ledger.TransferReceipt;
import com.akshat.ledgercore.ledger.TransferService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class TransferPostgresIT {
    @Autowired AccountService accounts;
    @Autowired FundingService funding;
    @Autowired TransferService transfers;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void transferCommitsExactPostingsAndConservesClaims() {
        UUID source = funded(10_000), destination = funded(500), actor = UUID.randomUUID();
        long reserve = reserve();
        var receipt = transfers.transfer(source, destination, actor, "INR", 2_500);
        assertEquals(source, receipt.sourceAccountId());
        assertEquals(destination, receipt.destinationAccountId());
        assertEquals(actor, receipt.actorId());
        assertEquals("INR", receipt.currency());
        assertEquals(2_500, receipt.amountMinor());
        assertEquals(7_500, balance(source));
        assertEquals(3_000, balance(destination));
        assertEquals(reserve, reserve());
        assertEquals(1, count("""
                SELECT count(*) FROM financial_transaction WHERE id=? AND kind='TRANSFER'
                AND source_account_id=? AND destination_account_id=? AND actor_id=?
                AND currency_code='INR' AND amount_minor=2500
                """, receipt.transactionId(), source, destination, actor));
        assertEquals(receipt.postedAt(), jdbc.queryForObject("""
                SELECT posted_at FROM journal WHERE id=? AND transaction_id=? AND state='POSTED'
                """, (rs, n) -> rs.getObject(1, OffsetDateTime.class).toInstant(), receipt.journalId(), receipt.transactionId()));
        assertEquals(2, count("SELECT count(*) FROM posting WHERE journal_id=?", receipt.journalId()));
        assertEquals(1, count("""
                SELECT count(*) FROM posting WHERE journal_id=? AND account_id=?
                AND direction='DEBIT' AND amount_minor=2500
                """, receipt.journalId(), source));
        assertEquals(1, count("""
                SELECT count(*) FROM posting WHERE journal_id=? AND account_id=?
                AND direction='CREDIT' AND amount_minor=2500
                """, receipt.journalId(), destination));
        assertConsistent();
    }

    @Test
    void exactBalanceCanBeSpentAndNextMinorUnitIsRejected() {
        UUID source = funded(1), destination = user(), actor = UUID.randomUUID();
        long reserve = reserve();
        transfers.transfer(source, destination, actor, "INR", 1);
        assertThrows(InsufficientFundsException.class, () -> transfers.transfer(source, destination, actor, "INR", 1));
        assertEquals(1, actorCount(actor));
        assertEquals(0, balance(source));
        assertEquals(1, balance(destination));
        assertEquals(reserve, reserve());
        assertConsistent();
    }

    @Test
    void insufficientFundsRollsBackAllTransferRows() {
        UUID source = funded(99), destination = user(), actor = UUID.randomUUID();
        long reserve = reserve();
        int journalCount = count("SELECT count(*) FROM journal");
        int postingCount = count("SELECT count(*) FROM posting");
        assertThrows(InsufficientFundsException.class, () -> transfers.transfer(source, destination, actor, "INR", 100));
        assertEquals(0, actorCount(actor));
        assertEquals(journalCount, count("SELECT count(*) FROM journal"));
        assertEquals(postingCount, count("SELECT count(*) FROM posting"));
        assertEquals(99, balance(source));
        assertEquals(0, balance(destination));
        assertEquals(reserve, reserve());
        assertConsistent();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MIN_VALUE, MonetaryPolicy.MAX_OPERATION_MINOR + 1, Long.MAX_VALUE})
    void invalidAmountsRejected(long amount) {
        UUID source = funded(100), destination = user(), actor = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> transfers.transfer(source, destination, actor, "INR", amount));
        assertEquals(0, actorCount(actor));
        assertEquals(100, balance(source));
        assertEquals(0, balance(destination));
    }

    @Test
    void invalidAccountAndCurrencyArgumentsRejected() {
        UUID source = funded(100), destination = user(), actor = UUID.randomUUID();
        UUID reserve = accounts.getSystemReserve("INR").accountId();
        assertThrows(IllegalArgumentException.class, () -> transfers.transfer(null, destination, actor, "INR", 1));
        assertThrows(IllegalArgumentException.class, () -> transfers.transfer(source, null, actor, "INR", 1));
        assertThrows(IllegalArgumentException.class, () -> transfers.transfer(source, destination, null, "INR", 1));
        assertThrows(IllegalArgumentException.class, () -> transfers.transfer(source, source, actor, "INR", 1));
        assertThrows(IllegalArgumentException.class, () -> transfers.transfer(source, destination, actor, "USD", 1));
        assertThrows(IllegalArgumentException.class, () -> transfers.transfer(source, destination, actor, null, 1));
        assertThrows(IllegalArgumentException.class, () -> transfers.transfer(reserve, destination, actor, "INR", 1));
        assertThrows(IllegalArgumentException.class, () -> transfers.transfer(source, reserve, actor, "INR", 1));
        assertThrows(AccountNotFoundException.class, () -> transfers.transfer(UUID.randomUUID(), destination, actor, "INR", 1));
        assertThrows(AccountNotFoundException.class, () -> transfers.transfer(source, UUID.randomUUID(), actor, "INR", 1));
        assertEquals(0, actorCount(actor));
        assertEquals(100, balance(source));
        assertEquals(0, balance(destination));
        assertConsistent();
    }

    @Test
    void outerRollbackAfterSuccessfulSealRestoresBothAccounts() {
        UUID source = funded(200), destination = funded(10), actor = UUID.randomUUID();
        long reserve = reserve();
        var receipt = new AtomicReference<TransferReceipt>();
        var abort = new IllegalStateException("test rollback");
        assertSame(abort, assertThrows(IllegalStateException.class, () ->
                transaction().executeWithoutResult(status -> {
                    receipt.set(transfers.transfer(source, destination, actor, "INR", 125));
                    assertEquals(75, balance(source));
                    assertEquals(135, balance(destination));
                    throw abort;
                })));
        assertAbsent(receipt.get().transactionId(), receipt.get().journalId());
        assertEquals(200, balance(source));
        assertEquals(10, balance(destination));
        assertEquals(reserve, reserve());
        assertConsistent();
    }

    @Test
    void rollbackAfterDatabaseRejectsPartialJournal() {
        UUID source = funded(200), destination = user(), actor = UUID.randomUUID();
        int before = count("SELECT count(*) FROM journal");
        RuntimeException failure = assertThrows(RuntimeException.class, () ->
                transaction().executeWithoutResult(status -> {
                    jdbc.execute("SET CONSTRAINTS journal_requires_seal IMMEDIATE");
                    transfers.transfer(source, destination, actor, "INR", 100);
                }));
        assertState("23514", failure);
        assertEquals(0, actorCount(actor));
        assertEquals(before, count("SELECT count(*) FROM journal"));
        assertEquals(200, balance(source));
        assertEquals(0, balance(destination));
        assertConsistent();
    }

    enum BadTransfer { WRONG_DIRECTION, WRONG_AMOUNT, WRONG_ACCOUNT, EXTRA_POSTING, MISSING_CREDIT,
        RESERVE_SOURCE, RESERVE_DESTINATION, OVERSPEND, UNSEALED }

    @ParameterizedTest
    @EnumSource(BadTransfer.class)
    void databaseRejectsInvalidDirectTransfers(BadTransfer invalid) {
        UUID source = funded(100), destination = user(), third = user();
        UUID reserve = accounts.getSystemReserve("INR").accountId();
        long reserveBefore = reserve();
        UUID tx = UUID.randomUUID(), journal = UUID.randomUUID();
        RuntimeException failure = assertThrows(RuntimeException.class, () ->
                transaction().executeWithoutResult(status -> {
                    UUID from = invalid == BadTransfer.RESERVE_SOURCE ? reserve : source;
                    UUID to = invalid == BadTransfer.RESERVE_DESTINATION ? reserve : destination;
                    long amount = invalid == BadTransfer.OVERSPEND ? 101 : 50;
                    jdbc.update("""
                            INSERT INTO financial_transaction
                                (id,kind,currency_code,amount_minor,source_account_id,destination_account_id,actor_id)
                            VALUES (?, 'TRANSFER', 'INR', ?, ?, ?, ?)
                            """, tx, amount, from, to, UUID.randomUUID());
                    jdbc.update("INSERT INTO journal(id,transaction_id,currency_code) VALUES (?,?,'INR')", journal, tx);
                    post(journal, from, invalid == BadTransfer.WRONG_DIRECTION ? "CREDIT" : "DEBIT", amount);
                    if (invalid != BadTransfer.MISSING_CREDIT) {
                        post(journal, invalid == BadTransfer.WRONG_ACCOUNT ? third : to,
                                invalid == BadTransfer.WRONG_DIRECTION ? "DEBIT" : "CREDIT",
                                invalid == BadTransfer.WRONG_AMOUNT ? amount - 1 : amount);
                    }
                    if (invalid == BadTransfer.EXTRA_POSTING) post(journal, third, "CREDIT", 1);
                    if (invalid != BadTransfer.UNSEALED) {
                        jdbc.update("UPDATE journal SET state='POSTED' WHERE id=?", journal);
                    }
                }));
        assertState(invalid == BadTransfer.OVERSPEND ? "P2001" : "23514", failure);
        assertAbsent(tx, journal);
        assertEquals(100, balance(source));
        assertEquals(0, balance(destination));
        assertEquals(0, balance(third));
        assertEquals(reserveBefore, reserve());
        assertConsistent();
    }

    @Test
    void eightCompetingSpendsCannotOverdrawOneSource() throws Exception {
        UUID source = funded(300), destination = user(), actor = UUID.randomUUID();
        long reserve = reserve();
        int clients = 8;
        var ready = new CountDownLatch(clients);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(clients)) {
            var futures = new ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < clients; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(60, TimeUnit.SECONDS));
                    try {
                        transfers.transfer(source, destination, actor, "INR", 100);
                        return true;
                    } catch (InsufficientFundsException expected) {
                        return false;
                    }
                }));
            }
            assertTrue(ready.await(60, TimeUnit.SECONDS));
            start.countDown();
            int committed = 0;
            for (var future : futures) if (future.get(60, TimeUnit.SECONDS)) committed++;
            assertEquals(3, committed);
        }
        assertEquals(3, actorCount(actor));
        assertEquals(0, balance(source));
        assertEquals(300, balance(destination));
        assertEquals(reserve, reserve());
        assertConsistent();
    }

    @Test
    void blockedTransferRechecksBalanceAfterCompetingCommit() throws Exception {
        UUID source = funded(100), firstDestination = user(), secondDestination = user();
        UUID actor = UUID.randomUUID();
        var workerPid = new java.util.concurrent.CompletableFuture<Integer>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var worker = transaction().execute(status -> {
                transfers.transfer(source, firstDestination, actor, "INR", 70);
                var future = executor.submit(() -> {
                    try {
                        transaction().executeWithoutResult(other -> {
                            workerPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                            transfers.transfer(source, secondDestination, actor, "INR", 40);
                        });
                        return false;
                    } catch (InsufficientFundsException expected) {
                        return true;
                    }
                });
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
                    assertTrue(blocked, "second session must wait for first transfer's database lock");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(ex);
                } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ex) {
                    throw new AssertionError(ex);
                }
                return future;
            });
            assertNotNull(worker);
            assertTrue(worker.get(60, TimeUnit.SECONDS), "blocked transfer must reject the updated balance");
        }
        assertEquals(1, actorCount(actor));
        assertEquals(30, balance(source));
        assertEquals(70, balance(firstDestination));
        assertEquals(0, balance(secondDestination));
        assertConsistent();
    }

    @Test
    void oppositeDirectionTransfersUseSameLockOrder() throws Exception {
        UUID a = funded(100), b = funded(100), actor = UUID.randomUUID();
        long reserve = reserve();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(60, TimeUnit.SECONDS));
                for (int i = 0; i < 20; i++) transfers.transfer(a, b, actor, "INR", 1);
                return true;
            });
            var second = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(60, TimeUnit.SECONDS));
                for (int i = 0; i < 20; i++) transfers.transfer(b, a, actor, "INR", 1);
                return true;
            });
            assertTrue(ready.await(60, TimeUnit.SECONDS));
            start.countDown();
            assertTrue(first.get(60, TimeUnit.SECONDS));
            assertTrue(second.get(60, TimeUnit.SECONDS));
        }
        assertEquals(40, actorCount(actor));
        assertEquals(100, balance(a));
        assertEquals(100, balance(b));
        assertEquals(reserve, reserve());
        assertConsistent();
    }

    @Test
    void simultaneousFundingAndTransferShareTheSameProjectionLock() throws Exception {
        UUID source = funded(100), destination = user(), actor = UUID.randomUUID();
        long reserve = reserve();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                assertTrue(start.await(60, TimeUnit.SECONDS));
                return funding.fund(source, actor, "INR", 20);
            });
            var second = executor.submit(() -> {
                assertTrue(start.await(60, TimeUnit.SECONDS));
                return transfers.transfer(source, destination, actor, "INR", 80);
            });
            start.countDown();
            assertNotNull(first.get(60, TimeUnit.SECONDS));
            assertNotNull(second.get(60, TimeUnit.SECONDS));
        }
        assertEquals(40, balance(source));
        assertEquals(80, balance(destination));
        assertEquals(reserve + 20, reserve());
        assertEquals(2, actorCount(actor));
        assertConsistent();
    }

    private UUID user() { return accounts.createUserAccount(UUID.randomUUID()).accountId(); }

    private UUID funded(long amount) {
        UUID id = user();
        funding.fund(id, UUID.randomUUID(), "INR", amount);
        return id;
    }

    private long balance(UUID id) { return accounts.getAccount(id).normalBalanceMinor(); }
    private long reserve() { return accounts.getSystemReserve("INR").normalBalanceMinor(); }
    private TransactionTemplate transaction() { return new TransactionTemplate(transactions); }
    private int count(String sql, Object... args) { return jdbc.queryForObject(sql, Integer.class, args); }
    private int actorCount(UUID actor) { return count("SELECT count(*) FROM financial_transaction WHERE actor_id=?", actor); }

    private void post(UUID journal, UUID account, String direction, long amount) {
        jdbc.update("""
                INSERT INTO posting(id,journal_id,account_id,currency_code,direction,amount_minor)
                VALUES (?,?,?,'INR',?,?)
                """, UUID.randomUUID(), journal, account, direction, amount);
    }

    private void assertAbsent(UUID transaction, UUID journal) {
        assertEquals(0, count("SELECT count(*) FROM financial_transaction WHERE id=?", transaction));
        assertEquals(0, count("SELECT count(*) FROM journal WHERE id=?", journal));
        assertEquals(0, count("SELECT count(*) FROM posting WHERE journal_id=?", journal));
    }

    private static void assertState(String expected, Throwable error) {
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
        var claims = jdbc.queryForObject("""
                SELECT COALESCE(sum(b.normal_balance_minor),0) FROM account_balance b
                JOIN account a ON a.id=b.account_id WHERE a.account_type='USER_LIABILITY'
                """, BigDecimal.class);
        assertEquals(0, BigDecimal.valueOf(reserve()).compareTo(claims));
    }
}
