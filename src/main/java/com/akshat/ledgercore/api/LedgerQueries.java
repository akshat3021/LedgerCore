package com.akshat.ledgercore.api;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class LedgerQueries {
    private static final String TX = """
            SELECT t.id,j.id AS journal_id,t.kind,t.source_account_id,t.destination_account_id,
                   t.currency_code,t.amount_minor,j.posted_at,t.reversal_of
              FROM financial_transaction t JOIN journal j ON j.transaction_id=t.id AND j.state='POSTED'
            """;
    private final JdbcTemplate jdbc;

    LedgerQueries(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    ApiModels.Page<ApiModels.Account> accounts(UUID owner, UUID after, int limit) {
        var rows = jdbc.query("""
                SELECT a.id,a.currency_code,a.status,a.created_at,b.normal_balance_minor
                FROM account a JOIN account_balance b ON b.account_id=a.id
                WHERE a.owner_id=? AND a.account_type='USER_LIABILITY'
                  AND (?::uuid IS NULL OR a.id>?)
                ORDER BY a.id LIMIT ?
                """, (rs, n) -> new ApiModels.Account(rs.getObject("id", UUID.class),
                rs.getString("currency_code"), rs.getString("status"), rs.getLong("normal_balance_minor"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant()), owner, after, after, limit + 1);
        return page(rows, limit, ApiModels.Account::accountId);
    }

    ApiModels.Page<ApiModels.Transaction> history(UUID owner, UUID account, UUID after, int limit) {
        var rows = jdbc.query(TX + """
                WHERE (t.source_account_id=? OR t.destination_account_id=?)
                  AND EXISTS (SELECT 1 FROM account a WHERE a.id=? AND a.owner_id=? AND a.account_type='USER_LIABILITY')
                  AND (?::uuid IS NULL OR t.id>?) ORDER BY t.id LIMIT ?
                """, LedgerQueries::transaction, account, account, account, owner, after, after, limit + 1);
        return page(rows, limit, ApiModels.Transaction::transactionId);
    }

    ApiModels.Transaction transaction(UUID owner, UUID id) {
        return jdbc.query(TX + """
                WHERE t.id=? AND EXISTS (SELECT 1 FROM account a
                    WHERE a.id IN (t.source_account_id,t.destination_account_id)
                      AND a.owner_id=? AND a.account_type='USER_LIABILITY')
                """, LedgerQueries::transaction, id, owner).stream().findFirst()
                .orElseThrow(ApiErrors.NotFound::new);
    }

    ApiModels.Journal journal(UUID owner, UUID id) {
        // Posted journals and account ownership are immutable.
        var t = transaction(owner, id);
        var postings = jdbc.query("""
                SELECT account_id,direction,amount_minor FROM posting
                WHERE journal_id=? ORDER BY direction
                """, (rs, n) -> new ApiModels.Posting(rs.getObject("account_id", UUID.class),
                rs.getString("direction"), rs.getLong("amount_minor")), t.journalId());
        return new ApiModels.Journal(t.journalId(), id, t.currency(), t.postedAt(), postings);
    }

    private static ApiModels.Transaction transaction(ResultSet rs, int n) throws SQLException {
        return new ApiModels.Transaction(rs.getObject("id", UUID.class), rs.getObject("journal_id", UUID.class),
                rs.getString("kind"), rs.getObject("source_account_id", UUID.class),
                rs.getObject("destination_account_id", UUID.class), rs.getString("currency_code"),
                rs.getLong("amount_minor"), rs.getObject("posted_at", OffsetDateTime.class).toInstant(),
                rs.getObject("reversal_of", UUID.class));
    }

    private static <T> ApiModels.Page<T> page(List<T> rows, int limit, java.util.function.Function<T, UUID> key) {
        var items = List.copyOf(rows.subList(0, Math.min(rows.size(), limit)));
        return new ApiModels.Page<>(items, rows.size() > limit ? key.apply(items.getLast()) : null);
    }
}
