package com.akshat.ledgercore.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class TestDatabaseGuardTest {
    private static final String TEST_URL = "jdbc:postgresql://localhost:5432/ledgercore_test";

    @Test
    void acceptsExplicitDedicatedDatabase() {
        assertDoesNotThrow(() -> TestDatabaseGuard.validate(TEST_URL, TEST_URL));
    }

    @Test
    void rejectsImplicitDefault() {
        assertThrows(IllegalStateException.class, () -> TestDatabaseGuard.validate(null, TEST_URL));
    }

    @Test
    void rejectsOverriddenEffectiveUrl() {
        assertThrows(IllegalStateException.class,
                () -> TestDatabaseGuard.validate(TEST_URL, "jdbc:postgresql://localhost:5432/ledgercore"));
    }

    @Test
    void rejectsIndependentFlywayUrl() {
        assertThrows(IllegalStateException.class, () -> TestDatabaseGuard.validateOverrides(
                TEST_URL, "jdbc:postgresql://localhost:5432/ledgercore", null));
    }

    @Test
    void rejectsIndependentHikariUrl() {
        assertThrows(IllegalStateException.class, () -> TestDatabaseGuard.validateOverrides(
                TEST_URL, null, "jdbc:postgresql://localhost:5432/ledgercore"));
    }

    @Test
    void allowsOverridesOnlyWhenTheyMatch() {
        assertDoesNotThrow(() -> TestDatabaseGuard.validateOverrides(TEST_URL, TEST_URL, TEST_URL));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:postgresql://localhost:5432/ledgercore",
            "jdbc:postgresql://localhost:5432/ledgercore_test?currentSchema=other",
            "jdbc:postgresql://user@localhost:5432/ledgercore_test",
            "jdbc:postgresql://localhost:5432/ledgercore_test#other",
            "jdbc:h2:mem:ledgercore_test",
            "jdbc:postgresql://localhost:5432/%6cedgercore_test"
    })
    void rejectsUnsafeOrAmbiguousUrls(String url) {
        assertThrows(IllegalStateException.class, () -> TestDatabaseGuard.validate(url, url));
    }
}
