package com.akshat.ledgercore.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.akshat.ledgercore.account.AccountSnapshot;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;

final class ApiModels {
    private ApiModels() {}

    record Account(UUID accountId, String currency, String status, long balanceMinor, Instant createdAt) {
        static Account from(AccountSnapshot a) {
            return new Account(a.accountId(), a.currency(), a.status(), a.normalBalanceMinor(), a.createdAt());
        }
    }
    record CreateAccount() {}
    record Transfer(@NotNull UUID sourceAccountId, @NotNull UUID destinationAccountId,
                    @NotNull String currency, @NotNull JsonNode amountMinor) {}
    record Funding(@NotNull UUID destinationAccountId, @NotNull String currency, @NotNull JsonNode amountMinor) {}
    record Reversal(@NotNull UUID originalTransactionId) {}
    record Transaction(UUID transactionId, UUID journalId, String kind, UUID sourceAccountId,
                       UUID destinationAccountId, String currency, long amountMinor, Instant postedAt,
                       UUID reversalOf) {}
    record Posting(UUID accountId, String direction, long amountMinor) {}
    record Journal(UUID journalId, UUID transactionId, String currency, Instant postedAt, List<Posting> postings) {}
    record Page<T>(List<T> items, UUID nextAfter) {}
    record Error(String code) {}

    static long amount(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
            throw new IllegalArgumentException("Expected integer minor units");
        }
        return node.longValue();
    }
}
