package com.akshat.ledgercore.ledger;

import java.sql.SQLException;
import java.util.UUID;
import java.util.regex.Pattern;

import com.akshat.ledgercore.account.AccountService;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Keyed internal writes. Actor IDs are trusted metadata, not authentication. */
@Service
public class IdempotentLedgerService {
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private final AccountService accounts;
    private final LedgerRepository ledger;
    private final IdempotencyRepository records;
    private final TransactionTemplate attempt;

    IdempotentLedgerService(AccountService accounts, LedgerRepository ledger, IdempotencyRepository records,
                            PlatformTransactionManager transactions) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.records = records;
        // JDBC nested transaction = savepoint. No REQUIRED service proxy is
        // invoked inside it, which could mark the whole transaction rollback-only.
        attempt = new TransactionTemplate(transactions);
        attempt.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public IdempotentResult fund(String key, UUID destination, UUID actor, String currency, long amount) {
        validateKey(key);
        return execute(key, LedgerRequest.fund(accounts, destination, actor, currency, amount));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public IdempotentResult transfer(String key, UUID source, UUID destination, UUID actor, String currency, long amount) {
        validateKey(key);
        return execute(key, LedgerRequest.transfer(accounts, source, destination, actor, currency, amount));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public IdempotentResult reverse(String key, UUID originalTransactionId, UUID actor) {
        validateKey(key);
        return execute(key, ledger.reversal(originalTransactionId, actor));
    }

    static void validateKey(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Idempotency key must contain 1–128 ASCII letters, digits, or ._:-");
        }
    }

    private IdempotentResult execute(String key, LedgerRequest request) {
        byte[] hash = request.fingerprint();
        if (records.claim(request, key, hash)) {
            UUID transactionId = null;
            IdempotentResult.Reason rejection = null;
            try {
                // Claim remains outside the savepoint. Only the explicitly
                // classified database business rejections can be persisted.
                transactionId = attempt.execute(status -> ledger.post(request).transactionId());
            } catch (LedgerRepository.AlreadyReversed duplicate) {
                rejection = IdempotentResult.Reason.ALREADY_REVERSED;
            } catch (DataAccessException failure) {
                if (!(failure.getMostSpecificCause() instanceof SQLException sql)) throw failure;
                if ("P2001".equals(sql.getSQLState())) rejection = IdempotentResult.Reason.INSUFFICIENT_FUNDS;
                else if ("P2002".equals(sql.getSQLState())) rejection = IdempotentResult.Reason.BALANCE_LIMIT;
                else throw failure;
            }
            records.complete(request, key, transactionId, rejection);
        }
        // Reconstruct both first response and replay from immutable DB facts.
        return records.read(request, key, hash);
    }
}
