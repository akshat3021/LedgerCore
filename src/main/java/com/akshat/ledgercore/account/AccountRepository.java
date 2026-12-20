package com.akshat.ledgercore.account;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class AccountRepository {
    private static final String ACCOUNT_SELECT = """
            SELECT a.id, a.owner_id, a.currency_code, a.account_type, a.status, a.created_at,
                   b.normal_balance_minor
            FROM account a
            LEFT JOIN account_balance b ON b.account_id = a.id AND b.currency_code = a.currency_code
            """;

    private final JdbcTemplate jdbc;

    AccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void insertUser(UUID accountId, UUID ownerId, String currency) {
        int inserted = jdbc.update("""
                INSERT INTO account(id, currency_code, account_type, owner_id)
                VALUES (?, ?, 'USER_LIABILITY', ?)
                """, accountId, currency, ownerId);
        if (inserted != 1) throw new IllegalStateException("User account insertion did not affect one row");
        // V2 initializes its zero balance projection in the same transaction.
    }

    Optional<AccountSnapshot> findById(UUID accountId) {
        return jdbc.query(ACCOUNT_SELECT + " WHERE a.id = ?", AccountRepository::map, accountId)
                .stream().findFirst();
    }

    Optional<AccountSnapshot> findReserve(String currency) {
        return jdbc.query(ACCOUNT_SELECT + " WHERE a.account_type = 'SYSTEM_RESERVE' AND a.currency_code = ?",
                AccountRepository::map, currency).stream().findFirst();
    }

    private static AccountSnapshot map(ResultSet rs, int rowNum) throws SQLException {
        Long balance = rs.getObject("normal_balance_minor", Long.class);
        if (balance == null) throw new IllegalStateException("Account balance projection is missing");
        return new AccountSnapshot(
                rs.getObject("id", UUID.class),
                rs.getObject("owner_id", UUID.class),
                rs.getString("currency_code"),
                AccountSnapshot.Type.valueOf(rs.getString("account_type")),
                rs.getString("status"),
                balance,
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
