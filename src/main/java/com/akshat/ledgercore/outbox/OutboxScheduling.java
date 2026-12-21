package com.akshat.ledgercore.outbox;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name="ledger.outbox.enabled",havingValue="true")
class OutboxScheduling {
    private final OutboxDispatcher dispatcher;

    OutboxScheduling(OutboxDispatcher dispatcher) { this.dispatcher=dispatcher; }

    @Scheduled(fixedDelay=1000)
    void poll() { dispatcher.poll(); }
}
