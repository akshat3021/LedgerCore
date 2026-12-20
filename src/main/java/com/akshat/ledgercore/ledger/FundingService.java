package com.akshat.ledgercore.ledger;

import java.util.UUID;

import com.akshat.ledgercore.account.AccountService;
import com.akshat.ledgercore.account.AccountSnapshot;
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
        if (destinationAccountId == null) throw new IllegalArgumentException("Destination account ID is required");
        if (actorId == null) throw new IllegalArgumentException("Actor ID is required");
        MonetaryPolicy.requireCurrency(currency);
        MonetaryPolicy.requireOperationAmount(amountMinor);

        AccountSnapshot destination = accounts.getAccount(destinationAccountId);
        if (destination.type() != AccountSnapshot.Type.USER_LIABILITY
                || !"ACTIVE".equals(destination.status()) || !currency.equals(destination.currency())) {
            throw new IllegalArgumentException("Funding requires an active user account in the requested currency");
        }
        AccountSnapshot reserve = accounts.getSystemReserve(currency);
        // The seal validates the template, serializes conflicting writers
        // and enforces balance limits on the actual locked balances.
        var posted = ledger.post(LedgerRepository.Kind.FUND, reserve.accountId(), destination.accountId(),
                actorId, currency, amountMinor);
        return new FundingReceipt(posted.transactionId(), posted.journalId(), reserve.accountId(),
                destination.accountId(), actorId, currency, amountMinor, posted.postedAt());
    }
}
