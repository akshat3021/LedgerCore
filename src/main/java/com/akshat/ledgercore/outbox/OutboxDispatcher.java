package com.akshat.ledgercore.outbox;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class OutboxDispatcher {
    private static final Logger LOG=LoggerFactory.getLogger(OutboxDispatcher.class);
    private final OutboxStore store;
    private final Timer polls;
    private final Counter infrastructureFailures;
    private final Counter deliveryFailures;
    private final Counter staleClaims;

    public OutboxDispatcher(OutboxStore store, MeterRegistry registry) {
        this.store=store;
        polls=registry.timer("ledgercore.outbox.poll");
        infrastructureFailures=registry.counter("ledgercore.outbox.infrastructure.failures");
        deliveryFailures=registry.counter("ledgercore.outbox.delivery.failures");
        staleClaims=registry.counter("ledgercore.outbox.stale.claims");
    }

    /** At most ten claims per poll. Never join a caller's ledger transaction. */
    @Transactional(propagation = Propagation.NEVER)
    public void poll() {
        polls.record(() -> {
            try {
                for (int i=0;i<10;i++) {
                    var claim=store.claim();
                    if (claim.isEmpty()) return;
                    var event=claim.get();
                    boolean received;
                    try {
                        received=store.deliver(event);
                    } catch (RuntimeException ex) {
                        deliveryFailures.increment();
                        LOG.warn("Outbox local delivery failed; checking durable receipt and retry state");
                        if (!store.fail(event)) staleClaims.increment();
                        continue;
                    }
                    if (!received || !store.acknowledge(event)) staleClaims.increment();
                }
            } catch (RuntimeException ex) {
                // Database/ack failures leave the lease recoverable. No raw SQL or credentials in logs.
                infrastructureFailures.increment();
                LOG.warn("Outbox poll interrupted; durable leases will recover");
            }
        });
    }
}
