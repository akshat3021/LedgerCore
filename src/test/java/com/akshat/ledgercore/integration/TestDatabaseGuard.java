package com.akshat.ledgercore.integration;

import java.net.URI;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/** Refuse to run integration migrations against the ordinary development database. */
public final class TestDatabaseGuard implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    @Override
    public void initialize(ConfigurableApplicationContext context) {
        var env = context.getEnvironment();
        env.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource(
                "testOutboxDisabled", java.util.Map.of("ledger.outbox.enabled", "false")));
        String effective = env.getProperty("spring.datasource.url");
        validate(env.getProperty("LEDGER_DB_URL"), effective);
        validateOverrides(effective, env.getProperty("spring.flyway.url"),
                env.getProperty("spring.datasource.hikari.jdbc-url"));
    }

    static void validateOverrides(String expected, String flywayUrl, String hikariUrl) {
        if ((flywayUrl != null && !expected.equals(flywayUrl))
                || (hikariUrl != null && !expected.equals(hikariUrl))) {
            throw new IllegalStateException("Integration test connection overrides must use LEDGER_DB_URL");
        }
    }

    static void validate(String explicit, String effective) {
        if (explicit == null || !explicit.equals(effective) || !explicit.startsWith("jdbc:postgresql://")) {
            throw new IllegalStateException("Set LEDGER_DB_URL to the dedicated ledgercore_test database");
        }
        URI uri;
        try {
            uri = URI.create(explicit.substring("jdbc:".length()));
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Invalid test database URL", ex);
        }
        if (uri.getHost() == null || !"/ledgercore_test".equals(uri.getRawPath())
                || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getUserInfo() != null) {
            throw new IllegalStateException("Integration tests require a simple PostgreSQL URL for ledgercore_test");
        }
    }
}
