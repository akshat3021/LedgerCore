package com.akshat.ledgercore.ledger;

import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class IdempotencyPolicyTest {
    private static final UUID ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID SOURCE = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID DESTINATION = UUID.fromString("00000000-0000-0000-0000-000000000003");

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" hello", "hello ", "a/b", "a\nb", "é", "a b"})
    void rejectsInvalidKeys(String key) {
        assertThrows(IllegalArgumentException.class, () -> IdempotentLedgerService.validateKey(key));
    }

    @Test
    void keyLengthAndAlphabet() {
        assertDoesNotThrow(() -> IdempotentLedgerService.validateKey("A0._:-"));
        assertDoesNotThrow(() -> IdempotentLedgerService.validateKey("a".repeat(128)));
        assertThrows(IllegalArgumentException.class, () -> IdempotentLedgerService.validateKey("a".repeat(129)));
    }

    @Test
    void canonicalFingerprintMatchesVersionOneGoldenVector() {
        var request = new LedgerRequest(LedgerRepository.Kind.TRANSFER, SOURCE, DESTINATION, ACTOR, "INR", 200);
        assertEquals("27e3e68c72980ad081937c5926d7e19253f03e2d4fac8a83a53fb349ac02ca7f", HexFormat.of().formatHex(request.fingerprint()));
        assertArrayEquals(request.fingerprint(), request.fingerprint());
    }

    @Test
    void reversalFingerprintIncludesOriginalAndMatchesGoldenVector() {
        UUID link = UUID.fromString("00000000-0000-0000-0000-000000000004");
        var request = new LedgerRequest(LedgerRepository.Kind.REVERSAL, SOURCE, DESTINATION, ACTOR, "INR", 200, link);
        assertEquals("9ac640afdce68f07466413e37053fcff26091b083594143a59fc85c3d19f3d89", HexFormat.of().formatHex(request.fingerprint()));
        var other = new LedgerRequest(LedgerRepository.Kind.REVERSAL, SOURCE, DESTINATION, ACTOR, "INR", 200, ACTOR);
        assertFalse(java.util.Arrays.equals(request.fingerprint(), other.fingerprint()));
    }

    @Test
    void fingerprintChangesAcrossOperationActorAccountsCurrencyAndAmount() {
        var original = new LedgerRequest(LedgerRepository.Kind.TRANSFER, SOURCE, DESTINATION, ACTOR, "INR", 200);
        var others = new LedgerRequest[]{
                new LedgerRequest(LedgerRepository.Kind.FUND, SOURCE, DESTINATION, ACTOR, "INR", 200),
                new LedgerRequest(LedgerRepository.Kind.TRANSFER, SOURCE, DESTINATION, DESTINATION, "INR", 200),
                new LedgerRequest(LedgerRepository.Kind.TRANSFER, DESTINATION, SOURCE, ACTOR, "INR", 200),
                new LedgerRequest(LedgerRepository.Kind.TRANSFER, SOURCE, ACTOR, ACTOR, "INR", 200),
                new LedgerRequest(LedgerRepository.Kind.TRANSFER, SOURCE, DESTINATION, ACTOR, "USD", 200),
                new LedgerRequest(LedgerRepository.Kind.TRANSFER, SOURCE, DESTINATION, ACTOR, "INR", 201)
        };
        for (var changed : others) assertFalse(java.util.Arrays.equals(original.fingerprint(), changed.fingerprint()));
    }
}
