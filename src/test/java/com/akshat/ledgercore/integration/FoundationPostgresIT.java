package com.akshat.ledgercore.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class FoundationPostgresIT {
    @Autowired JdbcTemplate jdbc;
    @Autowired TestRestTemplate http;

    @Test
    void migrationIsAppliedToRealPostgresql() {
        String version = jdbc.queryForObject("SELECT version()", String.class);
        assertNotNull(version);
        assertTrue(version.startsWith("PostgreSQL"));
        assertEquals(2, jdbc.queryForObject(
                "SELECT minor_unit_scale FROM ledger_currency WHERE currency_code = 'INR'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM ledger_currency", Integer.class));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success
                """, Integer.class));
    }

    @Test
    void rejectsUnapprovedCurrencyAndScale() {
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO ledger_currency VALUES ('USD', 2)"));
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("UPDATE ledger_currency SET minor_unit_scale = 3 WHERE currency_code = 'INR'"));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM ledger_currency", Integer.class));
    }

    @Test
    void healthIsPublicWithoutDatabaseDetails() {
        var response = http.getForEntity("/actuator/health", String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().contains("\"status\":\"UP\""));
        assertFalse(response.getBody().contains("components"));
        assertFalse(response.getBody().contains("details"));
    }

    @Test
    void unimplementedFinancialAndAdminRoutesAreDenied() {
        assertEquals(HttpStatus.FORBIDDEN,
                http.getForEntity("/api/accounts", String.class).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN,
                http.getForEntity("/actuator/env", String.class).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN,
                http.postForEntity("/api/transfers", "{}", String.class).getStatusCode());
    }
}
