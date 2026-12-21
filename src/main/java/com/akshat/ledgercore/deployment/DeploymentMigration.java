package com.akshat.ledgercore.deployment;

import org.flywaydb.core.Flyway;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.DriverManager;

/** One-shot owner process for the dedicated Compose database; never starts HTTP. */
public final class DeploymentMigration {
    private DeploymentMigration() {}

    public static void main(String[] args) throws Exception {
        String url = required("LEDGER_DB_URL");
        String user = required("LEDGER_DB_USER");
        String password = required("LEDGER_DB_PASSWORD");
        if (!"ledgercore_migrator".equals(user)) {
            throw new IllegalArgumentException("Deployment requires the dedicated migration identity");
        }
        try (var connection = DriverManager.getConnection(url, user, password);
             var statement = connection.createStatement();
             var result = statement.executeQuery("""
                 SELECT current_database() = 'ledgercore_demo'
                    AND current_user = 'ledgercore_migrator'
                    AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb
                    AND NOT rolreplication
                 FROM pg_roles WHERE rolname = current_user
                 """)) {
            if (!result.next() || !result.getBoolean(1)) {
                throw new IllegalStateException("Refusing to migrate outside the dedicated demo database");
            }
        }
        Flyway.configure().dataSource(url, user, password)
                .cleanDisabled(true).validateOnMigrate(true).baselineOnMigrate(false)
                .load().migrate();
        try (var connection = DriverManager.getConnection(url, user, password)) {
            ScriptUtils.executeSqlScript(connection,
                    new FileSystemResource("runtime-grants.sql"));
        }
        System.out.println("Demo migrations and runtime grants complete.");
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing " + name);
        }
        return value;
    }
}
