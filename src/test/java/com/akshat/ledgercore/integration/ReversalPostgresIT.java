package com.akshat.ledgercore.integration;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.akshat.ledgercore.account.AccountService;
import com.akshat.ledgercore.ledger.FundingService;
import com.akshat.ledgercore.ledger.IdempotencyConflictException;
import com.akshat.ledgercore.ledger.IdempotentLedgerService;
import com.akshat.ledgercore.ledger.IdempotentResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
class ReversalPostgresIT {
    @Autowired AccountService accounts;
    @Autowired FundingService funding;
    @Autowired IdempotentLedgerService keyed;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    private static final IdempotentResult.Rejected DUPLICATE =
            new IdempotentResult.Rejected(IdempotentResult.Reason.ALREADY_REVERSED);
    private static final IdempotentResult.Rejected INSUFFICIENT =
            new IdempotentResult.Rejected(IdempotentResult.Reason.INSUFFICIENT_FUNDS);

    @Test
    void compensationPreservesOriginalAndRestoresBalances() {
        var original = original();
        var tx = jdbc.queryForList("SELECT * FROM financial_transaction WHERE id=?", original.transactionId());
        var journal = jdbc.queryForList("SELECT * FROM journal WHERE id=?", original.journalId());
        var postings = jdbc.queryForList("SELECT * FROM posting WHERE journal_id=? ORDER BY id", original.journalId());
        long reserve = reserve();
        UUID actor = UUID.randomUUID();
        var reversal = posted(keyed.reverse("reverse", original.transactionId(), actor));
        assertNotEquals(original.transactionId(), reversal.transactionId());
        assertEquals(original.transactionId(), reversal.reversalOf());
        assertEquals(original.destinationAccountId(), reversal.sourceAccountId());
        assertEquals(original.sourceAccountId(), reversal.destinationAccountId());
        assertEquals(original.currency(), reversal.currency());
        assertEquals(original.amountMinor(), reversal.amountMinor());
        assertEquals(actor, reversal.actorId());
        assertEquals(tx, jdbc.queryForList("SELECT * FROM financial_transaction WHERE id=?", original.transactionId()));
        assertEquals(journal, jdbc.queryForList("SELECT * FROM journal WHERE id=?", original.journalId()));
        assertEquals(postings, jdbc.queryForList("SELECT * FROM posting WHERE journal_id=? ORDER BY id", original.journalId()));
        assertEquals(2, count("SELECT count(*) FROM posting WHERE journal_id=?", reversal.journalId()));
        assertEquals(1, count("SELECT count(*) FROM posting WHERE journal_id=? AND account_id=? AND direction='DEBIT' AND amount_minor=100",
                reversal.journalId(), original.destinationAccountId()));
        assertEquals(1, count("SELECT count(*) FROM posting WHERE journal_id=? AND account_id=? AND direction='CREDIT' AND amount_minor=100",
                reversal.journalId(), original.sourceAccountId()));
        assertRestored(original);
        assertEquals(reserve, reserve());
        funding.fund(original.destinationAccountId(), UUID.randomUUID(), "INR", 10);
        assertEquals(reversal, keyed.reverse("reverse", original.transactionId(), actor));
        assertEquals(DUPLICATE, keyed.reverse("other", original.transactionId(), actor));
        assertEquals(DUPLICATE, keyed.reverse("other", original.transactionId(), actor));
        assertEquals(DUPLICATE, keyed.reverse("new-actor", original.transactionId(), UUID.randomUUID()));
        assertEquals(1, reversals(original));
        assertEquals(2, claims(actor));
        assertEquals(10, balance(original.destinationAccountId()));
        assertConsistent();
    }

    @Test
    void fingerprintDistinguishesIdenticalTransfers() {
        UUID source = funded(200), destination = user(), actor = UUID.randomUUID();
        var first = transfer(source, destination, 100);
        var second = transfer(source, destination, 100);
        var result = keyed.reverse("key", first.transactionId(), actor);
        assertThrows(IdempotencyConflictException.class, () -> keyed.reverse("key", second.transactionId(), actor));
        assertEquals(result, keyed.reverse("key", first.transactionId(), actor));
        posted(keyed.reverse("second", second.transactionId(), actor));
        assertEquals(200, balance(source));
        assertEquals(0, balance(destination));
        assertConsistent();
    }

    @Test
    void ineligibleOriginalsNeverClaimKey() {
        var original = original();
        var fund = posted(keyed.fund("fund", user(), UUID.randomUUID(), "INR", 10));
        var reversal = posted(keyed.reverse("valid", original.transactionId(), UUID.randomUUID()));
        UUID actor = UUID.randomUUID();
        for (UUID id : List.of(fund.transactionId(), reversal.transactionId(), UUID.randomUUID())) {
            assertThrows(IllegalArgumentException.class, () -> keyed.reverse("invalid", id, actor));
        }
        assertThrows(IllegalArgumentException.class, () -> keyed.reverse("invalid", null, actor));
        assertThrows(IllegalArgumentException.class, () -> keyed.reverse("invalid", original.transactionId(), null));
        assertThrows(IllegalArgumentException.class, () -> keyed.reverse("bad key", original.transactionId(), actor));
        assertEquals(0, claims(actor));
        assertConsistent();
    }

    @Test
    void insufficientRecipientBalanceIsDurableAndNewKeyCanSucceed() {
        var original = original();
        UUID recipient = original.destinationAccountId(), actor = UUID.randomUUID();
        transfer(recipient, user(), 70);
        int journalCount = count("SELECT count(*) FROM journal");
        int postingCount = count("SELECT count(*) FROM posting");
        assertEquals(INSUFFICIENT, keyed.reverse("reject", original.transactionId(), actor));
        assertEquals(0, reversals(original));
        assertEquals(journalCount, count("SELECT count(*) FROM journal"));
        assertEquals(postingCount, count("SELECT count(*) FROM posting"));
        assertEquals(30, balance(recipient));
        funding.fund(recipient, UUID.randomUUID(), "INR", 70);
        assertEquals(INSUFFICIENT, keyed.reverse("reject", original.transactionId(), actor));
        posted(keyed.reverse("new", original.transactionId(), actor));
        assertEquals(2, claims(actor));
        assertRestored(original);
        assertConsistent();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void concurrentReversalsPostExactlyOnce(boolean sameKey) throws Exception {
        var original = original();
        UUID actor = UUID.randomUUID();
        var ready = new CountDownLatch(8);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(8)) {
            var futures = new ArrayList<Future<IdempotentResult>>();
            for (int i = 0; i < 8; i++) {
                String key = sameKey ? "same" : "request-" + i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(60, TimeUnit.SECONDS));
                    return keyed.reverse(key, original.transactionId(), actor);
                }));
            }
            assertTrue(ready.await(60, TimeUnit.SECONDS));
            start.countDown();
            var results = new ArrayList<IdempotentResult>();
            for (var future : futures) results.add(future.get(60, TimeUnit.SECONDS));
            var winners = results.stream().filter(IdempotentResult.Posted.class::isInstance).toList();
            assertEquals(sameKey ? 8 : 1, winners.size());
            if (sameKey) assertEquals(1, winners.stream().distinct().count());
            else assertEquals(7, results.stream().filter(DUPLICATE::equals).count());
        }
        assertEquals(sameKey ? 1 : 8, claims(actor));
        assertEquals(1, reversals(original));
        assertRestored(original);
        assertConsistent();
    }

    @Test
    void reversalAndCompetingSpendCannotBothDebitSameFunds() throws Exception {
        var original = original();
        UUID third = user(), actor = UUID.randomUUID();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var reversal = executor.submit(() -> {
                assertTrue(start.await(60, TimeUnit.SECONDS));
                return keyed.reverse("race", original.transactionId(), actor);
            });
            var spend = executor.submit(() -> {
                assertTrue(start.await(60, TimeUnit.SECONDS));
                return keyed.transfer("race", original.destinationAccountId(), third, actor, "INR", 100);
            });
            start.countDown();
            var result = reversal.get(60, TimeUnit.SECONDS);
            var other = spend.get(60, TimeUnit.SECONDS);
            if (result instanceof IdempotentResult.Posted) {
                assertEquals(INSUFFICIENT, other);
                assertEquals(100, balance(original.sourceAccountId()));
                assertEquals(0, balance(third));
            } else {
                assertEquals(INSUFFICIENT, result);
                posted(other);
                assertEquals(0, balance(original.sourceAccountId()));
                assertEquals(100, balance(third));
            }
            assertEquals(0, balance(original.destinationAccountId()));
        }
        assertEquals(2, claims(actor));
        assertConsistent();
    }

    @Test
    void rollbackReleasesLinkAndClaim() {
        var original = original();
        UUID actor = UUID.randomUUID();
        transaction().executeWithoutResult(status -> {
            posted(keyed.reverse("retry", original.transactionId(), actor));
            status.setRollbackOnly();
        });
        assertEquals(0, reversals(original));
        assertEquals(0, claims(actor));
        assertEquals(0, balance(original.sourceAccountId()));
        assertEquals(100, balance(original.destinationAccountId()));
        posted(keyed.reverse("retry", original.transactionId(), actor));
        assertRestored(original);
        assertConsistent();
    }

    @Test
    void competingReversalWaitsForRollbackThenAcquiresLink() throws Exception {
        var original = original();
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        var workerPid = new java.util.concurrent.CompletableFuture<Integer>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var worker = transaction().execute(status -> {
                posted(keyed.reverse("first", original.transactionId(), first));
                var future = executor.submit(() -> transaction().execute(other -> {
                    workerPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    return keyed.reverse("second", original.transactionId(), second);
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
                    assertTrue(blocked, "competing reversal must wait for original-link uniqueness");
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
            posted(worker.get(60, TimeUnit.SECONDS));
        }
        assertEquals(0, claims(first));
        assertEquals(1, claims(second));
        assertEquals(1, reversals(original));
        assertRestored(original);
        assertConsistent();
    }

    @Test
    void deferredCommitFailureReleasesLinkAndClaim() {
        var original = original();
        UUID actor = UUID.randomUUID();
        var failure = assertThrows(RuntimeException.class, () -> transaction().executeWithoutResult(status -> {
            posted(keyed.reverse("retry", original.transactionId(), actor));
            insertTransaction("TRANSFER", UUID.randomUUID(), original.sourceAccountId(), original.destinationAccountId(), 1, null);
        }));
        assertSqlState("23514", failure);
        assertEquals(0, reversals(original));
        assertEquals(0, claims(actor));
        posted(keyed.reverse("retry", original.transactionId(), actor));
        assertRestored(original);
        assertConsistent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"wrong-amount", "wrong-direction", "wrong-account", "fund", "reversal", "unsealed", "wrong-posting"})
    void databaseRejectsInvalidCompensation(String variant) {
        var original = original();
        UUID source = original.destinationAccountId(), destination = original.sourceAccountId();
        UUID link = original.transactionId();
        long amount = 100;
        if ("fund".equals(variant)) link = posted(keyed.fund("fund", user(), UUID.randomUUID(), "INR", 1)).transactionId();
        if ("reversal".equals(variant)) link = posted(keyed.reverse("reverse", link, UUID.randomUUID())).transactionId();
        if ("wrong-amount".equals(variant)) amount = 99;
        if ("wrong-direction".equals(variant)) { UUID swap = source; source = destination; destination = swap; }
        if ("wrong-account".equals(variant)) destination = user();
        UUID src = source, dst = destination, originalId = link;
        long value = amount;
        UUID candidate = UUID.randomUUID();
        var failure = assertThrows(RuntimeException.class, () -> transaction().executeWithoutResult(status -> {
            UUID reference = originalId;
            if ("unsealed".equals(variant)) {
                reference = UUID.randomUUID();
                insertTransaction("TRANSFER", reference, dst, src, value, null);
            }
            insertTransaction("REVERSAL", candidate, src, dst, value, reference);
            UUID journal = UUID.randomUUID();
            jdbc.update("INSERT INTO journal(id,transaction_id,currency_code) VALUES (?,?,'INR')", journal, candidate);
            jdbc.update("""
                    INSERT INTO posting(id,journal_id,account_id,currency_code,direction,amount_minor)
                    VALUES (?, ?, ?, 'INR','DEBIT',?), (?, ?, ?, 'INR','CREDIT',?)
                    """, UUID.randomUUID(), journal, src, value, UUID.randomUUID(), journal, dst,
                    "wrong-posting".equals(variant) ? value - 1 : value);
            jdbc.update("UPDATE journal SET state='POSTED' WHERE id=?", journal);
        }));
        assertSqlState("23514", failure);
        assertEquals(0, count("SELECT count(*) FROM financial_transaction WHERE id=?", candidate));
        assertConsistent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "self", "non-reversal", "unknown", "duplicate"})
    void databaseEnforcesOriginalLinkShapeAndUniqueness(String variant) {
        var original = original();
        if ("duplicate".equals(variant)) posted(keyed.reverse("reverse", original.transactionId(), UUID.randomUUID()));
        UUID candidate = UUID.randomUUID();
        UUID link = switch (variant) {
            case "missing" -> null;
            case "self" -> candidate;
            case "unknown" -> UUID.randomUUID();
            default -> original.transactionId();
        };
        var failure = assertThrows(RuntimeException.class, () -> transaction().executeWithoutResult(status ->
                insertTransaction("non-reversal".equals(variant) ? "TRANSFER" : "REVERSAL", candidate,
                        original.destinationAccountId(), original.sourceAccountId(), 100, link)));
        assertSqlState(switch (variant) {
            case "unknown" -> "23503";
            case "duplicate" -> "23505";
            default -> "23514";
        }, failure);
        assertEquals(0, count("SELECT count(*) FROM financial_transaction WHERE id=?", candidate));
        assertConsistent();
    }

    private void insertTransaction(String kind, UUID id, UUID source, UUID destination, long amount, UUID link) {
        jdbc.update("""
                INSERT INTO financial_transaction(id,kind,currency_code,amount_minor,source_account_id,destination_account_id,actor_id,reversal_of)
                VALUES (?,?,'INR',?,?,?,?,?)
                """, id, kind, amount, source, destination, UUID.randomUUID(), link);
    }

    private IdempotentResult.Posted original() { return transfer(funded(100), user(), 100); }
    private IdempotentResult.Posted transfer(UUID source, UUID destination, long amount) {
        return posted(keyed.transfer("transfer", source, destination, UUID.randomUUID(), "INR", amount));
    }
    private IdempotentResult.Posted posted(IdempotentResult result) { return assertInstanceOf(IdempotentResult.Posted.class, result); }
    private UUID user() { return accounts.createUserAccount(UUID.randomUUID()).accountId(); }
    private UUID funded(long amount) {
        UUID id = user();
        funding.fund(id, UUID.randomUUID(), "INR", amount);
        return id;
    }
    private long balance(UUID id) { return accounts.getAccount(id).normalBalanceMinor(); }
    private long reserve() { return accounts.getSystemReserve("INR").normalBalanceMinor(); }
    private int count(String sql, Object... args) { return jdbc.queryForObject(sql, Integer.class, args); }
    private int claims(UUID actor) { return count("SELECT count(*) FROM idempotency_record WHERE actor_id=?", actor); }
    private int reversals(IdempotentResult.Posted original) {
        return count("SELECT count(*) FROM financial_transaction WHERE reversal_of=?", original.transactionId());
    }
    private TransactionTemplate transaction() { return new TransactionTemplate(transactions); }
    private void assertRestored(IdempotentResult.Posted original) {
        assertEquals(100, balance(original.sourceAccountId()));
        assertEquals(0, balance(original.destinationAccountId()));
    }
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
