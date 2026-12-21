package com.akshat.ledgercore.integration;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class LedgerSchemaPostgresIT {
    private static final UUID RESERVE = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000002");
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;

    @Test
    void migrationsSeedExactlyOneReserveAndInitializeUserProjection() throws SQLException {
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '2' AND success", Integer.class));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '3' AND success", Integer.class));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '4' AND success", Integer.class));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '5' AND success", Integer.class));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM account WHERE account_type = 'SYSTEM_RESERVE'", Integer.class));
        assertEquals(RESERVE, jdbc.queryForObject(
                "SELECT id FROM account WHERE account_type = 'SYSTEM_RESERVE'", UUID.class));

        UUID user = UUID.randomUUID();
        transact(c -> createUser(c, user));
        assertEquals(0, balance(user));
        assertDerivedMatchesProjection();
    }

    @Test
    void fundingSealCommitsExactlyTwoPostingsAndBothProjections() throws SQLException {
        long before = balance(RESERVE);
        var funding = newFunding();
        transact(c -> completeFunding(c, funding, 10_000));
        assertEquals(before + 10_000, balance(RESERVE));
        assertEquals(10_000, balance(funding.user()));
        assertEquals("POSTED", jdbc.queryForObject("SELECT state FROM journal WHERE id = ?", String.class, funding.journal()));
        assertEquals(1, count("SELECT count(*) FROM journal WHERE id = ? AND posted_at IS NOT NULL", funding.journal()));
        assertEquals(2, count("SELECT count(*) FROM posting WHERE journal_id = ?", funding.journal()));
        assertEquals(0, jdbc.queryForObject("""
                SELECT sum(CASE WHEN direction='DEBIT' THEN amount_minor ELSE -amount_minor END)
                FROM posting WHERE journal_id = ?
                """, Long.class, funding.journal()));
        assertDerivedMatchesProjection();
    }

    @Test
    void transactionWithoutJournalFailsAtCommit() {
        var f = newFunding();
        assertCommitRejected(c -> {
            createUser(c, f.user());
            createTransaction(c, f, RESERVE, f.user(), 100, "INR");
        });
        assertFundingAbsent(f);
    }

    @Test
    void balancedDraftWithoutSealFailsAtCommit() {
        var f = newFunding();
        assertCommitRejected(c -> {
            createUser(c, f.user());
            createDraft(c, f, 100);
            post(c, f.journal(), RESERVE, "DEBIT", 100);
            post(c, f.journal(), f.user(), "CREDIT", 100);
        });
        assertFundingAbsent(f);
    }

    enum InvalidTemplate { MISSING_CREDIT, UNEQUAL_TOTALS, BOTH_WRONG_AMOUNTS, REVERSED_SIDES, WRONG_DESTINATION, EXTRA_POSTING }

    @ParameterizedTest
    @EnumSource(InvalidTemplate.class)
    void malformedFundingCannotBeSealed(InvalidTemplate invalid) {
        long before = balance(RESERVE);
        var f = newFunding();
        rejected("23514", c -> {
            createUser(c, f.user());
            createDraft(c, f, 100);
            if (invalid == InvalidTemplate.REVERSED_SIDES) {
                post(c, f.journal(), RESERVE, "CREDIT", 100);
                post(c, f.journal(), f.user(), "DEBIT", 100);
            } else {
                post(c, f.journal(), RESERVE, "DEBIT", invalid == InvalidTemplate.BOTH_WRONG_AMOUNTS ? 99 : 100);
                if (invalid != InvalidTemplate.MISSING_CREDIT) {
                    UUID destination = f.user();
                    if (invalid == InvalidTemplate.WRONG_DESTINATION) {
                        destination = UUID.randomUUID();
                        createUser(c, destination);
                    }
                    long credit = switch (invalid) {
                        case UNEQUAL_TOTALS, BOTH_WRONG_AMOUNTS -> 99;
                        default -> 100;
                    };
                    post(c, f.journal(), destination, "CREDIT", credit);
                }
                if (invalid == InvalidTemplate.EXTRA_POSTING) {
                    post(c, f.journal(), f.user(), "DEBIT", 1);
                }
            }
            seal(c, f.journal());
        });
        assertFundingAbsent(f);
        assertEquals(before, balance(RESERVE));
    }

    @Test
    void balancedJournalForNonReserveSourceIsRejected() {
        var f = newFunding();
        rejected("23514", c -> {
            UUID wrongSource = UUID.randomUUID();
            createUser(c, wrongSource);
            createUser(c, f.user());
            createTransaction(c, f, wrongSource, f.user(), 100, "INR");
            createJournal(c, f);
            post(c, f.journal(), wrongSource, "DEBIT", 100);
            post(c, f.journal(), f.user(), "CREDIT", 100);
            seal(c, f.journal());
        });
        assertFundingAbsent(f);
    }

    @Test
    void directlyInsertedPostedJournalIsRejected() {
        var f = newFunding();
        rejected("23514", c -> {
            createUser(c, f.user());
            createTransaction(c, f, RESERVE, f.user(), 100, "INR");
            execute(c, """
                    INSERT INTO journal(id, transaction_id, currency_code, state, posted_at)
                    VALUES (?, ?, 'INR', 'POSTED', CURRENT_TIMESTAMP)
                    """, f.journal(), f.tx());
        });
        assertFundingAbsent(f);
    }

    @Test
    void postedHistoryCannotBeChangedDeletedResealedOrExtended() throws SQLException {
        var f = newFunding();
        transact(c -> completeFunding(c, f, 100));
        long before = balance(RESERVE);
        rejected("23514", c -> execute(c, "UPDATE journal SET state = 'DRAFT' WHERE id = ?", f.journal()));
        rejected("23514", c -> seal(c, f.journal()));
        rejected("23514", c -> execute(c, "DELETE FROM journal WHERE id = ?", f.journal()));
        rejected("23514", c -> execute(c, "UPDATE posting SET amount_minor = 99 WHERE journal_id = ?", f.journal()));
        rejected("23514", c -> execute(c, "DELETE FROM posting WHERE journal_id = ?", f.journal()));
        rejected("23514", c -> post(c, f.journal(), f.user(), "DEBIT", 1));
        rejected("23514", c -> execute(c, "UPDATE financial_transaction SET amount_minor = 99 WHERE id = ?", f.tx()));
        rejected("23514", c -> execute(c, "DELETE FROM financial_transaction WHERE id = ?", f.tx()));
        rejected("23505", c -> execute(c, "INSERT INTO journal(id, transaction_id, currency_code) VALUES (?, ?, 'INR')",
                UUID.randomUUID(), f.tx()));
        assertEquals(2, count("SELECT count(*) FROM posting WHERE journal_id = ?", f.journal()));
        assertEquals(100, balance(f.user()));
        assertEquals(before, balance(RESERVE));
        assertDerivedMatchesProjection();
    }

    @Test
    void projectionsAndAccountIdentityCannotBeChangedDirectly() throws SQLException {
        var f = newFunding();
        transact(c -> completeFunding(c, f, 100));
        rejected("23514", c -> execute(c, "UPDATE account_balance SET normal_balance_minor = 999 WHERE account_id = ?", f.user()));
        rejected("23514", c -> execute(c, "DELETE FROM account_balance WHERE account_id = ?", f.user()));
        rejected("23514", c -> execute(c, "UPDATE account SET owner_id = ? WHERE id = ?", UUID.randomUUID(), f.user()));
        rejected("23514", c -> execute(c, "DELETE FROM account WHERE id = ?", f.user()));
        rejected("23514", c -> execute(c, "DELETE FROM ledger_currency WHERE currency_code = 'INR'"));
        rejected("23514", c -> execute(c, "TRUNCATE posting"));
        rejected("23514", c -> execute(c, "TRUNCATE idempotency_record"));
        assertEquals(100, balance(f.user()));
        assertDerivedMatchesProjection();
    }

    @Test
    void reserveUniquenessAndAccountOwnershipAreEnforced() {
        rejected("23505", c -> execute(c, "INSERT INTO account(id,currency_code,account_type) VALUES (?,'INR','SYSTEM_RESERVE')",
                UUID.randomUUID()));
        rejected("23514", c -> execute(c, "INSERT INTO account(id,currency_code,account_type) VALUES (?,'INR','USER_LIABILITY')",
                UUID.randomUUID()));
        rejected("23514", c -> execute(c, "INSERT INTO account(id,currency_code,account_type,owner_id) VALUES (?,'INR','SYSTEM_RESERVE',?)",
                UUID.randomUUID(), UUID.randomUUID()));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, 1_000_000_000_001L, Long.MAX_VALUE})
    void invalidTransactionAmountsAreRejected(long amount) {
        var f = newFunding();
        rejected("23514", c -> {
            createUser(c, f.user());
            createTransaction(c, f, RESERVE, f.user(), amount, "INR");
        });
        assertFundingAbsent(f);
    }

    @Test
    void unsupportedTransactionKindAndDuplicatePostingAreRejected() {
        var f = newFunding();
        rejected("23514", c -> {
            createUser(c, f.user());
            execute(c, """
                    INSERT INTO financial_transaction(id,kind,currency_code,amount_minor,source_account_id,destination_account_id,actor_id)
                    VALUES (?, 'WITHDRAW', 'INR', 100, ?, ?, ?)
                    """, f.tx(), RESERVE, f.user(), ACTOR);
        });
        rejected("23505", c -> {
            createUser(c, f.user());
            createDraft(c, f, 100);
            post(c, f.journal(), RESERVE, "DEBIT", 100);
            post(c, f.journal(), RESERVE, "DEBIT", 100);
        });
        assertFundingAbsent(f);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, 1_000_000_000_001L})
    void invalidPostingAmountsAreRejected(long amount) {
        var f = newFunding();
        rejected("23514", c -> {
            createUser(c, f.user());
            createDraft(c, f, 100);
            post(c, f.journal(), RESERVE, "DEBIT", amount);
        });
        assertFundingAbsent(f);
    }

    @Test
    void currencyAndDistinctAccountConstraintsAreEnforced() {
        var f = newFunding();
        rejected("23503", c -> {
            createUser(c, f.user());
            createTransaction(c, f, RESERVE, f.user(), 100, "USD");
        });
        rejected("23514", c -> createTransaction(c, f, RESERVE, RESERVE, 100, "INR"));
        rejected("23503", c -> {
            createUser(c, f.user());
            createDraft(c, f, 100);
            execute(c, """
                    INSERT INTO posting(id,journal_id,account_id,currency_code,direction,amount_minor)
                    VALUES (?, ?, ?, 'USD', 'DEBIT', 100)
                    """, UUID.randomUUID(), f.journal(), RESERVE);
        });
        assertFundingAbsent(f);
    }

    @Test
    void rollbackAfterSealRevertsProjectionsAndAllNewRows() throws SQLException {
        long before = balance(RESERVE);
        var f = newFunding();
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            completeFunding(c, f, 500);
            try (PreparedStatement statement = c.prepareStatement(
                    "SELECT normal_balance_minor FROM account_balance WHERE account_id = ?")) {
                statement.setObject(1, f.user());
                try (var rows = statement.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(500, rows.getLong(1));
                }
            }
            c.rollback();
        }
        assertEquals(before, balance(RESERVE));
        assertFundingAbsent(f);
        assertDerivedMatchesProjection();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void simultaneousFundingSharesReserveWithoutLostUpdate(boolean sameDestination) throws Exception {
        long before = balance(RESERVE);
        var first = newFunding();
        var second = sameDestination
                ? new Funding(first.user(), UUID.randomUUID(), UUID.randomUUID()) : newFunding();
        transact(c -> {
            createUser(c, first.user());
            if (!sameDestination) createUser(c, second.user());
        });
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> {
                transact(c -> {
                    prepareEntries(c, first, 700);
                    ready.countDown();
                    awaitStart(start);
                    seal(c, first.journal());
                });
                return null;
            });
            var b = executor.submit(() -> {
                transact(c -> {
                    prepareEntries(c, second, 900);
                    ready.countDown();
                    awaitStart(start);
                    seal(c, second.journal());
                });
                return null;
            });
            assertTrue(ready.await(60, TimeUnit.SECONDS));
            start.countDown();
            a.get(60, TimeUnit.SECONDS);
            b.get(60, TimeUnit.SECONDS);
        }
        assertEquals(before + 1600, balance(RESERVE));
        if (sameDestination) {
            assertEquals(1600, balance(first.user()));
        } else {
            assertEquals(700, balance(first.user()));
            assertEquals(900, balance(second.user()));
        }
        assertDerivedMatchesProjection();
    }

    private record Funding(UUID user, UUID tx, UUID journal) {}

    private static Funding newFunding() {
        return new Funding(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    }

    private static void createUser(Connection c, UUID user) throws SQLException {
        execute(c, "INSERT INTO account(id, currency_code, account_type, owner_id) VALUES (?, 'INR', 'USER_LIABILITY', ?)",
                user, UUID.randomUUID());
    }

    private static void createTransaction(Connection c, Funding f, UUID source, UUID destination, long amount, String currency)
            throws SQLException {
        execute(c, """
                INSERT INTO financial_transaction(id,kind,currency_code,amount_minor,source_account_id,destination_account_id,actor_id)
                VALUES (?, 'FUND', ?, ?, ?, ?, ?)
                """, f.tx(), currency, amount, source, destination, ACTOR);
    }

    private static void createJournal(Connection c, Funding f) throws SQLException {
        execute(c, "INSERT INTO journal(id, transaction_id, currency_code) VALUES (?, ?, 'INR')", f.journal(), f.tx());
    }

    private static void createDraft(Connection c, Funding f, long amount) throws SQLException {
        createTransaction(c, f, RESERVE, f.user(), amount, "INR");
        createJournal(c, f);
    }

    private static void post(Connection c, UUID journal, UUID account, String direction, long amount) throws SQLException {
        execute(c, """
                INSERT INTO posting(id,journal_id,account_id,currency_code,direction,amount_minor)
                VALUES (?, ?, ?, 'INR', ?, ?)
                """, UUID.randomUUID(), journal, account, direction, amount);
    }

    private static void seal(Connection c, UUID journal) throws SQLException {
        execute(c, "UPDATE journal SET state = 'POSTED' WHERE id = ?", journal);
    }

    private static void prepareEntries(Connection c, Funding f, long amount) throws SQLException {
        createDraft(c, f, amount);
        post(c, f.journal(), RESERVE, "DEBIT", amount);
        post(c, f.journal(), f.user(), "CREDIT", amount);
    }

    private static void completeFunding(Connection c, Funding f, long amount) throws SQLException {
        createUser(c, f.user());
        prepareEntries(c, f, amount);
        seal(c, f.journal());
    }

    private static void awaitStart(CountDownLatch start) throws SQLException {
        try {
            if (!start.await(60, TimeUnit.SECONDS)) {
                throw new SQLException("Timed out waiting for concurrent transaction");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted while waiting for concurrent transaction", ex);
        }
    }

    private static void execute(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(sql)) {
            s.setQueryTimeout(40);
            for (int i = 0; i < params.length; i++) {
                s.setObject(i + 1, params[i]);
            }
            s.executeUpdate();
        }
    }

    @FunctionalInterface
    private interface Work { void run(Connection c) throws SQLException; }

    private void transact(Work work) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try {
                work.run(c);
                c.commit();
            } catch (SQLException | RuntimeException | Error ex) {
                try { c.rollback(); } catch (SQLException rollback) { ex.addSuppressed(rollback); }
                throw ex;
            }
        }
    }

    private void rejected(String state, Work work) {
        SQLException ex = assertThrows(SQLException.class, () -> transact(work));
        assertEquals(state, ex.getSQLState(), ex.getMessage());
    }

    private void assertCommitRejected(Work work) {
        boolean[] reachedCommit = {false};
        rejected("23514", c -> {
            work.run(c);
            reachedCommit[0] = true;
        });
        assertTrue(reachedCommit[0], "failure must occur at COMMIT, not during a preceding statement");
    }

    private long balance(UUID account) {
        return jdbc.queryForObject("SELECT normal_balance_minor FROM account_balance WHERE account_id = ?", Long.class, account);
    }

    private int count(String sql, UUID id) {
        return jdbc.queryForObject(sql, Integer.class, id);
    }

    private void assertFundingAbsent(Funding f) {
        assertEquals(0, count("SELECT count(*) FROM account WHERE id = ?", f.user()));
        assertEquals(0, count("SELECT count(*) FROM account_balance WHERE account_id = ?", f.user()));
        assertEquals(0, count("SELECT count(*) FROM financial_transaction WHERE id = ?", f.tx()));
        assertEquals(0, count("SELECT count(*) FROM journal WHERE id = ?", f.journal()));
        assertEquals(0, count("SELECT count(*) FROM posting WHERE journal_id = ?", f.journal()));
    }

    private void assertDerivedMatchesProjection() {
        assertEquals(0, jdbc.queryForObject("""
                SELECT count(*) FROM ledger_derived_balance d
                FULL JOIN account_balance b USING(account_id)
                WHERE d.account_id IS NULL OR b.account_id IS NULL
                   OR d.currency_code <> b.currency_code OR d.normal_balance_minor <> b.normal_balance_minor
                """, Integer.class));
        BigDecimal totalClaims = jdbc.queryForObject("""
                SELECT COALESCE(sum(b.normal_balance_minor),0) FROM account_balance b
                JOIN account a ON a.id = b.account_id WHERE a.account_type = 'USER_LIABILITY'
                """, BigDecimal.class);
        assertEquals(0, BigDecimal.valueOf(balance(RESERVE)).compareTo(totalClaims));
    }
}
