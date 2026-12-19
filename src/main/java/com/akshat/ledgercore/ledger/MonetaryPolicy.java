package com.akshat.ledgercore.ledger;

/** The Phase 0 domain boundary: all simulated values are integer paise. */
public final class MonetaryPolicy {
    public static final String CURRENCY = "INR";
    public static final int MINOR_UNIT_SCALE = 2;
    public static final long MAX_OPERATION_MINOR = 1_000_000_000_000L;
    public static final long MAX_BALANCE_MINOR = 1_000_000_000_000_000L;

    private MonetaryPolicy() {}

    public static long requireOperationAmount(long amount) {
        if (amount <= 0 || amount > MAX_OPERATION_MINOR) {
            throw new IllegalArgumentException("Amount is outside the permitted minor-unit range");
        }
        return amount;
    }

    public static String requireCurrency(String currency) {
        if (!CURRENCY.equals(currency)) {
            throw new IllegalArgumentException("Unsupported currency");
        }
        return currency;
    }

    public static long requireBalance(long balance) {
        if (balance < 0 || balance > MAX_BALANCE_MINOR) {
            throw new IllegalArgumentException("Balance is outside the permitted minor-unit range");
        }
        return balance;
    }
}
