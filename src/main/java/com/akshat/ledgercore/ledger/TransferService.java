package com.akshat.ledgercore.ledger;

import java.sql.SQLException;
import java.util.UUID;

import com.akshat.ledgercore.account.AccountService;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Trusted internal operation; actor metadata is not authorization. */
@Service
public class TransferService {
    private final AccountService accounts;
    private final LedgerRepository ledger;

    TransferService(AccountService accounts, LedgerRepository ledger) {
        this.accounts = accounts;
        this.ledger = ledger;
    }

    @Transactional
    public TransferReceipt transfer(UUID sourceId, UUID destinationId, UUID actorId, String currency, long amountMinor) {
        var request = LedgerRequest.transfer(accounts, sourceId, destinationId, actorId, currency, amountMinor);

        // No balance precheck: only the database seal sees locked balances.
        // A failed SQL statement aborts the transaction; never catch and commit.
        try {
            var posted = ledger.post(request);
            return new TransferReceipt(posted.transactionId(), posted.journalId(), sourceId, destinationId,
                    actorId, currency, amountMinor, posted.postedAt());
        } catch (DataAccessException failure) {
            if (failure.getMostSpecificCause() instanceof SQLException sql && "P2001".equals(sql.getSQLState())) {
                throw new InsufficientFundsException(failure);
            }
            throw failure;
        }
    }

}
