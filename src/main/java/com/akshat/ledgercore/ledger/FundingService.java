package com.akshat.ledgercore.ledger;

import java.util.UUID;

import com.akshat.ledgercore.account.AccountService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Internal simulated funding only. The actor is audit metadata supplied by a
 * trusted caller, not proof of authorization. No idempotency or automatic retry.
 */
@Service
public class FundingService {
    private final AccountService accounts;
    private final LedgerRepository ledger;

    FundingService(AccountService accounts, LedgerRepository ledger) {
        this.accounts = accounts;
        this.ledger = ledger;
    }

    @Transactional
    public FundingReceipt fund(UUID destinationAccountId, UUID actorId, String currency, long amountMinor) {
        var request = LedgerRequest.fund(accounts, destinationAccountId, actorId, currency, amountMinor);
        var posted = ledger.post(request);
        return new FundingReceipt(posted.transactionId(), posted.journalId(), request.sourceId(),
                destinationAccountId, actorId, currency, amountMinor, posted.postedAt());
    }
}
