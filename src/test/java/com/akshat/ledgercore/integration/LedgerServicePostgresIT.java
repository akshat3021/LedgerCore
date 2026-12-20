package com.akshat.ledgercore.integration;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import com.akshat.ledgercore.account.AccountNotFoundException;
import com.akshat.ledgercore.account.AccountService;
import com.akshat.ledgercore.account.AccountSnapshot;
import com.akshat.ledgercore.ledger.FundingReceipt;
import com.akshat.ledgercore.ledger.FundingService;
import com.akshat.ledgercore.ledger.MonetaryPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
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
class LedgerServicePostgresIT {
    @Autowired AccountService accounts;
    @Autowired FundingService funding;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void createsUserAccountWithZeroProjectionAndReadsItBack() {
        UUID owner = UUID.randomUUID();
        AccountSnapshot created = accounts.createUserAccount(owner);
        assertEquals(owner, created.ownerId());
        assertEquals("INR", created.currency());
        assertEquals(AccountSnapshot.Type.USER_LIABILITY, created.type());
        assertEquals("ACTIVE", created.status());
        assertEquals(0, created.normalBalanceMinor());
        assertNotNull(created.createdAt());
        assertEquals(created, accounts.getAccount(created.accountId()));
        assertEquals(1, count("SELECT count(*) FROM account_balance WHERE account_id = ?", created.accountId()));
        assertEquals(0, count("SELECT count(*) FROM posting WHERE account_id = ?", created.accountId()));
        assertConsistent();
    }

    @Test
    void distinctAccountsOfSameOwnerStayIndependent() {
        UUID owner = UUID.randomUUID();
        var first = accounts.createUserAccount(owner);
        var second = accounts.createUserAccount(owner);
        assertNotEquals(first.accountId(), second.accountId());
        funding.fund(first.accountId(), UUID.randomUUID(), "INR", 30);
        assertEquals(30, accounts.getAccount(first.accountId()).normalBalanceMinor());
        assertEquals(0, accounts.getAccount(second.accountId()).normalBalanceMinor());
        assertConsistent();
    }

    @Test
    void readsOneSystemReserve() {
        var reserve = accounts.getSystemReserve("INR");
        assertEquals(AccountSnapshot.Type.SYSTEM_RESERVE, reserve.type());
        assertNull(reserve.ownerId());
        assertEquals("ACTIVE", reserve.status());
        assertEquals(reserve, accounts.getAccount(reserve.accountId()));
        assertConsistent();
    }

    @Test
    void rejectsMissingOwnerAndAccountIdentifiers() {
        assertThrows(IllegalArgumentException.class, () -> accounts.createUserAccount(null));
        assertThrows(IllegalArgumentException.class, () -> accounts.getAccount(null));
        assertThrows(AccountNotFoundException.class, () -> accounts.getAccount(UUID.randomUUID()));
        assertThrows(IllegalArgumentException.class, () -> accounts.getSystemReserve("USD"));
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 10_000})
    void fundReturnsDurableReceiptAndCorrectPostings(long amount) {
        var target = userAccount();
        var reserve = accounts.getSystemReserve("INR");
        UUID actor = UUID.randomUUID();

        FundingReceipt receipt = funding.fund(target.accountId(), actor, "INR", amount);
        assertEquals(actor, receipt.actorId());
        assertEquals("INR", receipt.currency());
        assertEquals(amount, receipt.amountMinor());
        assertEquals(reserve.accountId(), receipt.sourceAccountId());
        assertEquals(target.accountId(), receipt.destinationAccountId());
        assertNotNull(receipt.postedAt());
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM financial_transaction
                WHERE id=? AND kind='FUND' AND currency_code='INR' AND source_account_id=?
                  AND destination_account_id=? AND actor_id=? AND amount_minor=?
                """, Integer.class, receipt.transactionId(), reserve.accountId(), target.accountId(), actor, amount));
        assertEquals(receipt.postedAt(), jdbc.queryForObject("""
                SELECT posted_at FROM journal WHERE id=? AND transaction_id=? AND state='POSTED'
                """, (rs, i) -> rs.getObject(1, OffsetDateTime.class).toInstant(),
                receipt.journalId(), receipt.transactionId()));
        assertEquals(2, count("SELECT count(*) FROM posting WHERE journal_id=?", receipt.journalId()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM posting WHERE journal_id=? AND account_id=?
                  AND direction='DEBIT' AND currency_code='INR' AND amount_minor=?
                """, Integer.class, receipt.journalId(), reserve.accountId(), amount));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM posting WHERE journal_id=? AND account_id=?
                  AND direction='CREDIT' AND currency_code='INR' AND amount_minor=?
                """, Integer.class, receipt.journalId(), target.accountId(), amount));
        assertEquals(amount, accounts.getAccount(target.accountId()).normalBalanceMinor());
        assertEquals(reserve.normalBalanceMinor() + amount,
                accounts.getSystemReserve("INR").normalBalanceMinor());
        assertConsistent();
    }

    @Test
    void fundingRepeatedPayloadCreatesDistinctOperationsUntilIdempotencyExists() {
        var target = userAccount();
        UUID actor = UUID.randomUUID();
        long reserveBefore = reserveBalance();
        var first = funding.fund(target.accountId(), actor, "INR", 100);
        var second = funding.fund(target.accountId(), actor, "INR", 100);
        assertNotEquals(first.transactionId(), second.transactionId());
        assertNotEquals(first.journalId(), second.journalId());
        assertEquals(2, actorTransactions(actor));
        assertEquals(200, accounts.getAccount(target.accountId()).normalBalanceMinor());
        assertEquals(reserveBefore + 200, reserveBalance());
        assertConsistent();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MIN_VALUE, MonetaryPolicy.MAX_OPERATION_MINOR + 1, Long.MAX_VALUE})
    void invalidAmountsDoNotCreateFinancialTransactions(long amount) {
        var target = userAccount();
        UUID actor = UUID.randomUUID();
        long before = reserveBalance();
        assertThrows(IllegalArgumentException.class, () -> funding.fund(target.accountId(), actor, "INR", amount));
        assertUnfunded(target, actor, before);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"USD", "inr", " INR"})
    void invalidCurrenciesDoNotCreateFinancialTransactions(String currency) {
        var target = userAccount();
        UUID actor = UUID.randomUUID();
        long before = reserveBalance();
        assertThrows(IllegalArgumentException.class, () -> funding.fund(target.accountId(), actor, currency, 100));
        assertUnfunded(target, actor, before);
    }

    @Test
    void missingActorAndDestinationAreRejectedWithoutWrites() {
        var target = userAccount();
        UUID actor = UUID.randomUUID();
        long before = reserveBalance();
        assertThrows(IllegalArgumentException.class, () -> funding.fund(target.accountId(), null, "INR", 100));
        assertThrows(IllegalArgumentException.class, () -> funding.fund(null, actor, "INR", 100));
        assertUnfunded(target, actor, before);
    }

    @Test
    void unknownDestinationAndReserveDestinationAreRejected() {
        UUID actor = UUID.randomUUID();
        UUID missing = UUID.randomUUID();
        var reserve = accounts.getSystemReserve("INR");
        assertThrows(AccountNotFoundException.class, () -> funding.fund(missing, actor, "INR", 100));
        assertThrows(IllegalArgumentException.class, () -> funding.fund(reserve.accountId(), actor, "INR", 100));
        assertEquals(0, actorTransactions(actor));
        assertEquals(reserve.normalBalanceMinor(), reserveBalance());
    }

    @Test
    void accountCreationAndFundingJoinCallerTransactionAndRollbackTogether() {
        UUID owner = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        long before = reserveBalance();
        var account = new AtomicReference<AccountSnapshot>();
        var receipt = new AtomicReference<FundingReceipt>();
        var abort = new IllegalStateException("intentional test rollback");

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () ->
                transaction().executeWithoutResult(status -> {
                    account.set(accounts.createUserAccount(owner));
                    receipt.set(funding.fund(account.get().accountId(), actor, "INR", 321));
                    assertEquals(321, accounts.getAccount(account.get().accountId()).normalBalanceMinor());
                    throw abort;
                }));
        assertSame(abort, thrown);
        assertNotNull(receipt.get());
        UUID id = account.get().accountId();
        assertThrows(AccountNotFoundException.class, () -> accounts.getAccount(id));
        assertEquals(0, count("SELECT count(*) FROM account_balance WHERE account_id=?", id));
        assertAbsent(receipt.get());
        assertEquals(before, reserveBalance());
        assertConsistent();
    }

    @Test
    void outerRollbackRestoresAnExistingFundedAccount() {
        var target = userAccount();
        funding.fund(target.accountId(), UUID.randomUUID(), "INR", 12);
        long before = reserveBalance();
        var receipt = new AtomicReference<FundingReceipt>();
        var abort = new IllegalStateException("intentional rollback after funding seal");
        assertSame(abort, assertThrows(IllegalStateException.class, () ->
                transaction().executeWithoutResult(status -> {
                    receipt.set(funding.fund(target.accountId(), UUID.randomUUID(), "INR", 99));
                    assertEquals(111, accounts.getAccount(target.accountId()).normalBalanceMinor());
                    throw abort;
                })));
        assertAbsent(receipt.get());
        assertEquals(12, accounts.getAccount(target.accountId()).normalBalanceMinor());
        assertEquals(before, reserveBalance());
        assertConsistent();
    }

    @Test
    void databaseRejectionAfterTransactionInsertRollsBackPartialWrites() {
        var target = userAccount();
        UUID actor = UUID.randomUUID();
        long before = reserveBalance();

        RuntimeException thrown = assertThrows(RuntimeException.class, () ->
                transaction().executeWithoutResult(status -> {
                    // Transaction-link check stays deferred, but deliberately
                    // make draft-journal validation immediate for this transaction.
                    // The first FUND row is inserted, then journal insertion fails.
                    jdbc.execute("SET CONSTRAINTS journal_requires_seal IMMEDIATE");
                    funding.fund(target.accountId(), actor, "INR", 100);
                }));
        assertSqlState("23514", thrown);
        assertUnfunded(target, actor, before);
        assertConsistent();
    }

    @Test
    void deferredCommitFailureDiscardsAlreadySealedServiceFunding() {
        var target = userAccount();
        var reserve = accounts.getSystemReserve("INR");
        UUID actor = UUID.randomUUID();
        UUID orphan = UUID.randomUUID();
        var receipt = new AtomicReference<FundingReceipt>();
        var reachedCommit = new AtomicBoolean(false);

        RuntimeException thrown = assertThrows(RuntimeException.class, () ->
                transaction().executeWithoutResult(status -> {
                    receipt.set(funding.fund(target.accountId(), actor, "INR", 200));
                    jdbc.update("""
                            INSERT INTO financial_transaction(id,kind,currency_code,amount_minor,
                                source_account_id,destination_account_id,actor_id)
                            VALUES (?, 'FUND', 'INR', 1, ?, ?, ?)
                            """, orphan, reserve.accountId(), target.accountId(), actor);
                    reachedCommit.set(true);
                }));
        assertTrue(reachedCommit.get(), "expected the failure at commit rather than during service execution");
        assertSqlState("23514", thrown);
        assertAbsent(receipt.get());
        assertEquals(0, count("SELECT count(*) FROM financial_transaction WHERE id=?", orphan));
        assertUnfunded(target, actor, reserve.normalBalanceMinor());
        assertConsistent();
    }

    @Test
    void concurrentServiceFundingOfSameUserDoesNotLoseUpdates() throws Exception {
        var target = userAccount();
        UUID actor = UUID.randomUUID();
        long before = reserveBalance();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(60, TimeUnit.SECONDS));
                return funding.fund(target.accountId(), actor, "INR", 700);
            });
            var second = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(60, TimeUnit.SECONDS));
                return funding.fund(target.accountId(), actor, "INR", 900);
            });
            assertTrue(ready.await(60, TimeUnit.SECONDS));
            start.countDown();
            assertNotEquals(first.get(60, TimeUnit.SECONDS).transactionId(),
                    second.get(60, TimeUnit.SECONDS).transactionId());
        }
        assertEquals(1600, accounts.getAccount(target.accountId()).normalBalanceMinor());
        assertEquals(before + 1600, reserveBalance());
        assertEquals(2, actorTransactions(actor));
        assertConsistent();
    }

    private AccountSnapshot userAccount() {
        return accounts.createUserAccount(UUID.randomUUID());
    }

    private TransactionTemplate transaction() {
        return new TransactionTemplate(transactions);
    }

    private long reserveBalance() {
        return accounts.getSystemReserve("INR").normalBalanceMinor();
    }

    private int count(String sql, UUID id) {
        return jdbc.queryForObject(sql, Integer.class, id);
    }

    private int actorTransactions(UUID actor) {
        return count("SELECT count(*) FROM financial_transaction WHERE actor_id=?", actor);
    }

    private void assertUnfunded(AccountSnapshot target, UUID actor, long reserveBefore) {
        assertEquals(0, actorTransactions(actor));
        assertEquals(target.normalBalanceMinor(), accounts.getAccount(target.accountId()).normalBalanceMinor());
        assertEquals(reserveBefore, reserveBalance());
    }

    private void assertAbsent(FundingReceipt receipt) {
        assertEquals(0, count("SELECT count(*) FROM financial_transaction WHERE id=?", receipt.transactionId()));
        assertEquals(0, count("SELECT count(*) FROM journal WHERE id=?", receipt.journalId()));
        assertEquals(0, count("SELECT count(*) FROM posting WHERE journal_id=?", receipt.journalId()));
    }

    private static void assertSqlState(String state, Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && state.equals(sql.getSQLState())) return;
        }
        fail("Expected SQLSTATE " + state, thrown);
    }

    private void assertConsistent() {
        assertEquals(0, jdbc.queryForObject("""
                SELECT count(*) FROM ledger_derived_balance d FULL JOIN account_balance b USING(account_id)
                WHERE d.account_id IS NULL OR b.account_id IS NULL
                   OR d.currency_code <> b.currency_code OR d.normal_balance_minor <> b.normal_balance_minor
                """, Integer.class));
        BigDecimal claims = jdbc.queryForObject("""
                SELECT COALESCE(sum(b.normal_balance_minor),0) FROM account_balance b
                JOIN account a ON a.id=b.account_id WHERE a.account_type='USER_LIABILITY'
                """, BigDecimal.class);
        assertEquals(0, BigDecimal.valueOf(reserveBalance()).compareTo(claims));
    }
}
