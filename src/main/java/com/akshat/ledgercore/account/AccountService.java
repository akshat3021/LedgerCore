package com.akshat.ledgercore.account;

import java.util.UUID;

import com.akshat.ledgercore.ledger.MonetaryPolicy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Trusted internal account operations. No authentication or HTTP exposure is
 * implied by accepting an owner UUID.
 */
@Service
public class AccountService {
    private final AccountRepository accounts;

    AccountService(AccountRepository accounts) {
        this.accounts = accounts;
    }

    @Transactional
    public AccountSnapshot createUserAccount(UUID ownerId) {
        if (ownerId == null) throw new IllegalArgumentException("Owner ID is required");
        UUID accountId = UUID.randomUUID();
        accounts.insertUser(accountId, ownerId, MonetaryPolicy.CURRENCY);
        return requireAccount(accountId);
    }

    @Transactional(readOnly = true)
    public AccountSnapshot getAccount(UUID accountId) {
        if (accountId == null) throw new IllegalArgumentException("Account ID is required");
        return requireAccount(accountId);
    }

    @Transactional(readOnly = true)
    public AccountSnapshot getSystemReserve(String currency) {
        MonetaryPolicy.requireCurrency(currency);
        return accounts.findReserve(currency)
                .orElseThrow(() -> new IllegalStateException("System reserve account is missing"));
    }

    private AccountSnapshot requireAccount(UUID accountId) {
        return accounts.findById(accountId).orElseThrow(() -> new AccountNotFoundException(accountId));
    }
}
