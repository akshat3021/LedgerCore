package com.akshat.ledgercore.outbox;

import java.util.UUID;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import com.akshat.ledgercore.account.AccountService;
import com.akshat.ledgercore.integration.TestDatabaseGuard;
import com.akshat.ledgercore.ledger.FundingService;
import com.akshat.ledgercore.ledger.IdempotentLedgerService;
import com.akshat.ledgercore.ledger.IdempotentResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class OutboxPostgresIT {
    @Autowired JdbcTemplate jdbc;
    @Autowired AccountService accounts;
    @Autowired FundingService funding;
    @Autowired IdempotentLedgerService keyed;
    @Autowired OutboxStore store;
    @Autowired OutboxDispatcher dispatcher;
    @Autowired OutboxMonitor monitor;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void everyPostedJournalHasExactlyOneEventIncludingBackfilledHistory() {
        assertEquals(1,count("SELECT count(*) FROM flyway_schema_history WHERE version='7' AND success"));
        event();
        assertEquals(0,count("""
                SELECT count(*) FROM journal j FULL JOIN outbox_event e ON e.event_id=j.transaction_id
                WHERE j.id IS NULL OR e.event_id IS NULL OR j.state<>'POSTED'
                    OR j.posted_at IS DISTINCT FROM e.occurred_at
                """));
        assertEquals(count("SELECT count(*) FROM journal"),count("SELECT count(*) FROM outbox_event"));
    }

    @Test
    void fundTransferReversalAndReplaysCreateOnlyThreeEvents() {
        UUID a=user(),b=user(),actor=UUID.randomUUID();
        var f=posted(keyed.fund("f",a,actor,"INR",100));
        var t=posted(keyed.transfer("t",a,b,actor,"INR",30));
        var r=posted(keyed.reverse("r",t.transactionId(),actor));
        assertEquals(f,keyed.fund("f",a,actor,"INR",100));
        assertEquals(t,keyed.transfer("t",a,b,actor,"INR",30));
        assertEquals(r,keyed.reverse("r",t.transactionId(),actor));
        assertEquals(3,count("""
                SELECT count(*) FROM outbox_event e JOIN financial_transaction t ON e.event_id=t.id
                WHERE t.actor_id=?
                """,actor));
        for (var receipt : new IdempotentResult.Posted[]{f,t,r}) {
            assertEquals(1,count("SELECT count(*) FROM outbox_event WHERE event_id=? AND state='PENDING'",receipt.transactionId()));
        }
    }

    @Test
    void rejectionAndAccountCreationDoNotEnqueue() {
        long before=count("SELECT count(*) FROM outbox_event");
        UUID a=user(),b=user(),actor=UUID.randomUUID();
        assertInstanceOf(IdempotentResult.Rejected.class,keyed.transfer("no",a,b,actor,"INR",10));
        assertInstanceOf(IdempotentResult.Rejected.class,keyed.transfer("no",a,b,actor,"INR",10));
        assertEquals(before,count("SELECT count(*) FROM outbox_event"));
    }

    @Test
    void outerRollbackRemovesEventJournalAndIdempotency() {
        UUID account=user(),actor=UUID.randomUUID();
        UUID id=new TransactionTemplate(transactions).execute(status -> {
            var posted=posted(keyed.fund("rollback",account,actor,"INR",100));
            assertEquals(1,count("SELECT count(*) FROM outbox_event WHERE event_id=?",posted.transactionId()));
            status.setRollbackOnly();
            return posted.transactionId();
        });
        assertEquals(0,count("SELECT count(*) FROM outbox_event WHERE event_id=?",id));
        assertEquals(0,count("SELECT count(*) FROM journal WHERE transaction_id=?",id));
        assertEquals(0,count("SELECT count(*) FROM idempotency_record WHERE actor_id=?",actor));
        assertEquals(0,accounts.getAccount(account).normalBalanceMinor());
    }

    @Test
    void otherConnectionCannotClaimUncommittedLedgerEvent() throws Exception {
        drain();
        UUID account=user();
        try (var executor=Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                var posted=funding.fund(account,UUID.randomUUID(),"INR",1);
                assertEquals(1,count("SELECT count(*) FROM outbox_event WHERE event_id=?",posted.transactionId()));
                try {
                    assertTrue(executor.submit(store::claim).get(5,TimeUnit.SECONDS).isEmpty());
                } catch (Exception e) { throw new AssertionError(e); }
            });
        }
        var claim=store.claim().orElseThrow();
        assertTrue(store.deliver(claim)); assertTrue(store.acknowledge(claim));
    }

    @Test
    void enqueueFailureRollsBackFinancialWrite() {
        // Guarded disposable DB only. Reject the next event INSERT; remove constraint even on failure.
        UUID account=user(),actor=UUID.randomUUID();
        long before=count("SELECT count(*) FROM outbox_event");
        jdbc.execute("ALTER TABLE outbox_event ADD CONSTRAINT test_outbox_insert_failure CHECK (false) NOT VALID");
        try {
            assertThrows(DataIntegrityViolationException.class,() -> keyed.fund("fail",account,actor,"INR",1));
            assertEquals(0,count("SELECT count(*) FROM financial_transaction WHERE actor_id=?",actor));
            assertEquals(0,count("SELECT count(*) FROM idempotency_record WHERE actor_id=?",actor));
            assertEquals(0,accounts.getAccount(account).normalBalanceMinor());
            assertEquals(before,count("SELECT count(*) FROM outbox_event"));
        } finally {
            jdbc.execute("ALTER TABLE outbox_event DROP CONSTRAINT test_outbox_insert_failure");
        }
        assertInstanceOf(IdempotentResult.Posted.class,keyed.fund("fail",account,actor,"INR",1));
    }

    @Test
    void concurrentClaimsAreDistinct() throws Exception {
        drain();
        UUID first=event(),second=event();
        try (var executor=Executors.newFixedThreadPool(2)) {
            var a=executor.submit(store::claim);
            var b=executor.submit(store::claim);
            var c1=a.get(5,TimeUnit.SECONDS).orElseThrow();
            var c2=b.get(5,TimeUnit.SECONDS).orElseThrow();
            assertEquals(Set.of(first,second),Set.of(c1.eventId(),c2.eventId()));
            assertEquals(1,c1.attempt()); assertEquals(1,c2.attempt());
            assertTrue(store.deliver(c1)); assertTrue(store.acknowledge(c1));
            assertTrue(store.deliver(c2)); assertTrue(store.acknowledge(c2));
        }
    }

    @Test
    void skipLockedDoesNotWaitForLockedCandidate() throws Exception {
        drain(); UUID locked=event(),other=event();
        try (var executor=Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT event_id FROM outbox_event WHERE event_id=? FOR UPDATE",UUID.class,locked);
                try {
                    var claim=executor.submit(store::claim).get(5,TimeUnit.SECONDS).orElseThrow();
                    assertEquals(other,claim.eventId());
                    assertTrue(store.deliver(claim)); assertTrue(store.acknowledge(claim));
                } catch (Exception e) { throw new AssertionError(e); }
            });
        }
        dispatcher.poll(); assertEquals("DELIVERED",state(locked));
    }

    @Test
    void acknowledgementRequiresDurableReceipt() {
        var c=freshClaim();
        assertFalse(store.acknowledge(c));
        assertTrue(store.deliver(c)); assertTrue(store.acknowledge(c));
        assertFalse(store.acknowledge(c)); assertEquals("DELIVERED",state(c.eventId()));
    }

    @Test
    void expiredLeaseCanBeReclaimedAndOldTokenIsFenced() {
        var old=freshClaim(); expire(old);
        assertFalse(store.deliver(old)); assertFalse(store.acknowledge(old)); assertFalse(store.fail(old));
        var next=store.claim().orElseThrow();
        assertEquals(old.eventId(),next.eventId()); assertNotEquals(old.token(),next.token());
        assertEquals(2,next.attempt());
        assertFalse(store.deliver(old)); assertFalse(store.fail(old)); assertFalse(store.acknowledge(old));
        assertTrue(store.deliver(next)); assertTrue(store.acknowledge(next));
    }

    @Test
    void crashAfterReceiptBeforeAckIsDeduplicatedOnRecovery() {
        var old=freshClaim();
        assertTrue(store.deliver(old)); assertTrue(store.deliver(old));
        assertEquals(1,receipts(old.eventId()));
        assertEquals("IN_FLIGHT",state(old.eventId()));
        expire(old);
        var next=store.claim().orElseThrow();
        assertTrue(store.deliver(next)); assertTrue(store.acknowledge(next));
        assertEquals(old.eventId(),next.eventId()); assertEquals(1,receipts(old.eventId()));
    }

    @Test
    void retryBackoffAndFifthFailureBecomeTerminal() {
        var c=freshClaim(); UUID id=c.eventId();
        for (int attempt=1;attempt<=5;attempt++) {
            assertEquals(attempt,c.attempt());
            var before=jdbc.queryForObject("SELECT clock_timestamp()",java.time.OffsetDateTime.class);
            assertTrue(store.fail(c));
            if (attempt<5) {
                assertEquals("PENDING",state(id));
                var available=jdbc.queryForObject("SELECT available_at FROM outbox_event WHERE event_id=?",
                        java.time.OffsetDateTime.class,id);
                assertFalse(available.isBefore(before.plusSeconds(1L << (attempt-1))));
                // Keep the not-due assertion deterministic even on a paused/slow machine.
                jdbc.update("UPDATE outbox_event SET available_at=clock_timestamp()+interval '1 hour' WHERE event_id=?",id);
                assertTrue(store.claim().isEmpty());
                due(id); c=store.claim().orElseThrow();
            }
        }
        assertEquals("DEAD",state(id)); assertEquals(0,receipts(id));
        assertTrue(store.claim().isEmpty());
        assertEquals("DELIVERY_FAILED",jdbc.queryForObject("SELECT last_error FROM outbox_event WHERE event_id=?",String.class,id));
    }

    @Test
    void finalExpiredLeaseWithoutReceiptIsDead() {
        var c=finalClaim(); expire(c);
        assertTrue(store.claim().isEmpty());
        assertEquals("DEAD",state(c.eventId()));
        assertEquals("LEASE_EXHAUSTED",jdbc.queryForObject("SELECT last_error FROM outbox_event WHERE event_id=?",String.class,c.eventId()));
    }

    @Test
    void finalExpiredLeaseWithReceiptIsRecoveredAsDelivered() {
        var c=finalClaim(); assertTrue(store.deliver(c)); expire(c);
        assertTrue(store.claim().isEmpty()); assertEquals("DELIVERED",state(c.eventId()));
        assertEquals(1,receipts(c.eventId()));
    }

    @Test
    void ambiguousFailureAfterReceiptResolvesAsDelivered() {
        var c=freshClaim(); assertTrue(store.deliver(c)); assertTrue(store.fail(c));
        assertEquals("DELIVERED",state(c.eventId())); assertEquals(1,receipts(c.eventId()));
    }

    @Test
    void dispatcherRecordsActualDeliveryFailureAndRetries() {
        drain(); UUID id=event();
        long before=monitor.snapshot().worker().deliveryFailures();
        jdbc.execute("ALTER TABLE outbox_receipt ADD CONSTRAINT test_receipt_failure CHECK (event_id <> '"+id+"') NOT VALID");
        try {
            dispatcher.poll();
            assertEquals("PENDING",state(id)); assertEquals(0,receipts(id));
            assertEquals(before+1,monitor.snapshot().worker().deliveryFailures());
        } finally {
            jdbc.execute("ALTER TABLE outbox_receipt DROP CONSTRAINT test_receipt_failure");
        }
        due(id); dispatcher.poll();
        assertEquals("DELIVERED",state(id)); assertEquals(1,receipts(id));
    }

    @Test
    void boundedPollAndTelemetryReflectActualQueue() {
        drain();
        var before=monitor.snapshot();
        for (int i=0;i<11;i++) event();
        dispatcher.poll();
        var after=monitor.snapshot();
        assertFalse(after.worker().enabled());
        assertEquals(1,after.queue().pending());
        assertEquals(before.queue().delivered()+10,after.queue().delivered());
        assertEquals(before.queue().receipts()+10,after.queue().receipts());
        assertEquals(before.worker().polls()+1,after.worker().polls());
        assertTrue(after.worker().totalPollMillis()>=before.worker().totalPollMillis());
        assertEquals(3,monitor.recent(3).size());
        assertThrows(IllegalArgumentException.class,() -> monitor.recent(101));
        dispatcher.poll(); assertEquals(0,monitor.snapshot().queue().pending());
    }

    @Test
    void terminalStateAndReceiptAreImmutable() {
        var c=freshClaim(); assertTrue(store.deliver(c)); assertTrue(store.acknowledge(c));
        UUID id=c.eventId();
        assertThrows(DataIntegrityViolationException.class,() -> jdbc.update("UPDATE outbox_event SET attempts=2 WHERE event_id=?",id));
        assertThrows(DataIntegrityViolationException.class,() -> jdbc.update("DELETE FROM outbox_event WHERE event_id=?",id));
        assertThrows(DataIntegrityViolationException.class,() -> jdbc.update("DELETE FROM outbox_receipt WHERE event_id=?",id));
        assertThrows(DataIntegrityViolationException.class,() -> jdbc.update("UPDATE outbox_receipt SET received_at=clock_timestamp() WHERE event_id=?",id));
    }

    private UUID user() {return accounts.createUserAccount(UUID.randomUUID()).accountId();}
    private UUID event() {return funding.fund(user(),UUID.randomUUID(),"INR",1).transactionId();}
    private IdempotentResult.Posted posted(IdempotentResult result) {return assertInstanceOf(IdempotentResult.Posted.class,result);}
    private long count(String sql,Object... args) {return jdbc.queryForObject(sql,Long.class,args);}
    private long receipts(UUID id) {return count("SELECT count(*) FROM outbox_receipt WHERE event_id=?",id);}
    private String state(UUID id) {return jdbc.queryForObject("SELECT state FROM outbox_event WHERE event_id=?",String.class,id);}
    private void expire(OutboxStore.Claim c) {jdbc.update("UPDATE outbox_event SET lease_until=clock_timestamp()-interval '1 second' WHERE event_id=?",c.eventId());}
    private void due(UUID id) {jdbc.update("UPDATE outbox_event SET available_at=clock_timestamp()-interval '1 second' WHERE event_id=?",id);}
    private OutboxStore.Claim freshClaim() {
        drain(); UUID id=event(); var c=store.claim().orElseThrow(); assertEquals(id,c.eventId()); return c;
    }
    private OutboxStore.Claim finalClaim() {
        var c=freshClaim();
        for (int i=1;i<5;i++) {expire(c); c=store.claim().orElseThrow();}
        assertEquals(5,c.attempt()); return c;
    }
    private void drain() {
        // Tests use a persistent disposable database. Drain earlier cases/backfilled
        // history through the real worker, never delete immutable ledger/outbox rows.
        for (int i=0;i<2000;i++) {
            long remaining=count("SELECT count(*) FROM outbox_event WHERE state IN ('PENDING','IN_FLIGHT')");
            if (remaining==0) return;
            dispatcher.poll();
        }
        fail("Test queue did not drain; use a fresh dedicated ledgercore_test database");
    }
}
