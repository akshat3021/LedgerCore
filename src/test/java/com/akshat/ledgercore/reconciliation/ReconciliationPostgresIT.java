package com.akshat.ledgercore.reconciliation;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.akshat.ledgercore.account.AccountService;
import com.akshat.ledgercore.integration.TestDatabaseGuard;
import com.akshat.ledgercore.ledger.IdempotentLedgerService;
import com.akshat.ledgercore.ledger.IdempotentResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static com.akshat.ledgercore.reconciliation.ReconciliationReport.Code.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class ReconciliationPostgresIT {
    @Autowired AccountService accounts;
    @Autowired IdempotentLedgerService keyed;
    @Autowired ReconciliationService reconciliation;
    @Autowired ReconciliationRepository repository;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void healthyLedgerIncludesFundingTransferReversalAndZeroAccounts() {
        UUID actor=UUID.randomUUID(), source=user(), destination=user();
        user();
        var fund=posted(keyed.fund("fund",source,actor,"INR",100));
        var transfer=posted(keyed.transfer("transfer",source,destination,actor,"INR",100));
        posted(keyed.reverse("reverse",transfer.transactionId(),actor));
        assertInstanceOf(IdempotentResult.Rejected.class,keyed.reverse("again",transfer.transactionId(),actor));
        var report=reconciliation.reconcile();
        assertTrue(report.consistent(),report.discrepancies().toString());
        assertTrue(report.accountsChecked()>=3);
        assertTrue(report.transactionsChecked()>=3);
        assertNotNull(report.snapshotAt());
        assertEquals(fund,keyed.fund("fund",source,actor,"INR",100));
        assertTrue(reconciliation.reconcile().consistent());
    }

    @Test
    void projectionDriftAndMissingProjectionAreReportedWithoutRepair() {
        UUID actor=UUID.randomUUID(), a=user(), b=user();
        posted(keyed.fund("fund",a,actor,"INR",100));
        // Privileged, rollback-only fault injection against the dedicated test DB.
        // No production DML or trigger changes commit.
        transaction().executeWithoutResult(status -> {
            jdbc.execute("ALTER TABLE account_balance DISABLE TRIGGER balance_managed");
            jdbc.update("UPDATE account_balance SET normal_balance_minor=101 WHERE account_id=?",a);
            jdbc.update("DELETE FROM account_balance WHERE account_id=?",b);
            var report=repository.inspect();
            assertFinding(report,PROJECTION_MISMATCH,a.toString(),"INR:100","INR:101");
            assertFinding(report,PROJECTION_MISMATCH,b.toString(),"INR:0","missing projection");
            assertEquals(101L,jdbc.queryForObject("SELECT normal_balance_minor FROM account_balance WHERE account_id=?",Long.class,a));
            status.setRollbackOnly();
        });
        assertTrue(reconciliation.reconcile().consistent());
    }

    @Test
    void malformedPostingDetectsTemplateAndReserveDiscrepancies() {
        UUID actor=UUID.randomUUID(), a=user();
        var fund=posted(keyed.fund("fund",a,actor,"INR",100));
        transaction().executeWithoutResult(status -> {
            jdbc.execute("ALTER TABLE posting DISABLE TRIGGER posting_immutable");
            jdbc.update("UPDATE posting SET amount_minor=99 WHERE journal_id=? AND direction='CREDIT'",fund.journalId());
            var report=repository.inspect();
            assertCode(report,JOURNAL_TEMPLATE,fund.journalId().toString());
            assertCode(report,RESERVE_MISMATCH,"INR");
            assertFinding(report,PROJECTION_MISMATCH,a.toString(),"INR:99","INR:100");
            status.setRollbackOnly();
        });
        assertTrue(reconciliation.reconcile().consistent());
    }

    @Test
    void invalidReversalLinkAndFingerprintAreDetected() {
        UUID a=user(), b=user(), actor=UUID.randomUUID();
        var fund=posted(keyed.fund("fund",a,actor,"INR",100));
        var original=posted(keyed.transfer("transfer",a,b,actor,"INR",100));
        var reversal=posted(keyed.reverse("reverse",original.transactionId(),actor));
        transaction().executeWithoutResult(status -> {
            jdbc.execute("ALTER TABLE financial_transaction DISABLE TRIGGER transaction_immutable");
            jdbc.update("UPDATE financial_transaction SET reversal_of=? WHERE id=?",fund.transactionId(),reversal.transactionId());
            var report=repository.inspect();
            assertCode(report,REVERSAL_LINK,reversal.transactionId().toString());
            assertCode(report,IDEMPOTENCY_OUTCOME,reversal.transactionId().toString());
            status.setRollbackOnly();
        });
        assertTrue(reconciliation.reconcile().consistent());
    }

    @Test
    void unfinishedTransactionAndPendingClaimAreDetectedBeforeRollback() {
        UUID a=user(), b=user(), actor=UUID.randomUUID(), tx=UUID.randomUUID();
        transaction().executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO financial_transaction(id,kind,currency_code,amount_minor,source_account_id,destination_account_id,actor_id)
                    VALUES (?,'TRANSFER','INR',1,?,?,?)
                    """,tx,a,b,actor);
            jdbc.update("INSERT INTO idempotency_record(actor_id,operation,request_key,request_hash) VALUES (?,'TRANSFER','pending',?)",actor,new byte[32]);
            var report=repository.inspect();
            assertCode(report,JOURNAL_LINK,tx.toString());
            assertCode(report,IDEMPOTENCY_OUTCOME,actor.toString());
            status.setRollbackOnly();
        });
        assertTrue(reconciliation.reconcile().consistent());
    }

    @Test
    void serviceUsesIndependentCommittedSnapshotOutsideCallerWrites() {
        long before=reconciliation.reconcile().accountsChecked();
        transaction().executeWithoutResult(status -> {
            user();
            assertEquals(before+1,jdbc.queryForObject("SELECT count(*) FROM account",Long.class));
            assertEquals(before,reconciliation.reconcile().accountsChecked());
            status.setRollbackOnly();
        });
        assertEquals(before,reconciliation.reconcile().accountsChecked());
    }

    @Test
    void consistentSnapshotRemainsStableWhileAnotherTransactionCommits() {
        UUID a=user(), actor=UUID.randomUUID();
        var tx=transaction();
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        tx.setReadOnly(true);
        try (var worker=Executors.newSingleThreadExecutor()) {
            long before=tx.execute(status -> {
                var first=repository.inspect();
                try {
                    posted(worker.submit(() -> keyed.fund("fund",a,actor,"INR",100)).get(30,TimeUnit.SECONDS));
                } catch (Exception ex) { throw new AssertionError(ex); }
                var second=repository.inspect();
                assertEquals(first.transactionsChecked(),second.transactionsChecked());
                assertEquals(first.discrepancies(),second.discrepancies());
                assertTrue(second.consistent());
                return first.transactionsChecked();
            });
            var after=reconciliation.reconcile();
            assertEquals(before+1,after.transactionsChecked());
            assertTrue(after.consistent());
        }
    }

    private TransactionTemplate transaction() { return new TransactionTemplate(transactions); }
    private UUID user() { return accounts.createUserAccount(UUID.randomUUID()).accountId(); }
    private static IdempotentResult.Posted posted(IdempotentResult result) {
        return assertInstanceOf(IdempotentResult.Posted.class,result);
    }
    private static void assertCode(ReconciliationReport report, ReconciliationReport.Code code, String subject) {
        assertTrue(report.discrepancies().stream().anyMatch(d -> d.code()==code && d.subject().equals(subject)),report.toString());
    }
    private static void assertFinding(ReconciliationReport report, ReconciliationReport.Code code, String subject,
                                      String expected, String actual) {
        assertTrue(report.discrepancies().contains(new ReconciliationReport.Discrepancy(code,subject,expected,actual)),report.toString());
    }
}
