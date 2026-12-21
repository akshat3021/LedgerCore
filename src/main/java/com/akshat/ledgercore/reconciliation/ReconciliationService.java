package com.akshat.ledgercore.reconciliation;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Internal, on-demand audit. Never mutates, repairs or authorizes ledger writes. */
@Service
public class ReconciliationService {
    private final ReconciliationRepository repository;

    ReconciliationService(ReconciliationRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    public ReconciliationReport reconcile() {
        return repository.inspect();
    }
}
