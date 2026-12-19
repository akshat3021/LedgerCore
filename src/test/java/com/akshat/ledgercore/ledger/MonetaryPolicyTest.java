package com.akshat.ledgercore.ledger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class MonetaryPolicyTest {
    @ParameterizedTest
    @ValueSource(longs = {1, 2500, 1_000_000_000_000L})
    void acceptsValidOperationAmounts(long amount) {
        assertEquals(amount, MonetaryPolicy.requireOperationAmount(amount));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MIN_VALUE, 1_000_000_000_001L, Long.MAX_VALUE})
    void rejectsInvalidOperationAmounts(long amount) {
        assertThrows(IllegalArgumentException.class, () -> MonetaryPolicy.requireOperationAmount(amount));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 10_000, 1_000_000_000_000_000L})
    void acceptsValidBalances(long balance) {
        assertEquals(balance, MonetaryPolicy.requireBalance(balance));
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, Long.MIN_VALUE, 1_000_000_000_000_001L, Long.MAX_VALUE})
    void rejectsInvalidBalances(long balance) {
        assertThrows(IllegalArgumentException.class, () -> MonetaryPolicy.requireBalance(balance));
    }

    @Test
    void onlySupportsExactInr() {
        assertEquals("INR", MonetaryPolicy.requireCurrency("INR"));
        assertThrows(IllegalArgumentException.class, () -> MonetaryPolicy.requireCurrency("USD"));
        assertThrows(IllegalArgumentException.class, () -> MonetaryPolicy.requireCurrency("inr"));
        assertThrows(IllegalArgumentException.class, () -> MonetaryPolicy.requireCurrency(null));
        assertEquals(2, MonetaryPolicy.MINOR_UNIT_SCALE);
    }
}
