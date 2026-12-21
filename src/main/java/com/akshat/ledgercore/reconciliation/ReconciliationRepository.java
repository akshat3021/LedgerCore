package com.akshat.ledgercore.reconciliation;

import java.time.OffsetDateTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ReconciliationRepository {
    private final JdbcTemplate jdbc;

    ReconciliationRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    // Caller owns a consistent snapshot. No derived-balance view, write-path
    // helper, projection writer or mutable Java balance cache is used.
    ReconciliationReport inspect() {
        var summary = jdbc.queryForObject("""
                SELECT statement_timestamp() AS snapshot_at,
                       (SELECT count(*) FROM account) AS accounts,
                       (SELECT count(*) FROM financial_transaction) AS transactions
                """, (rs, n) -> new ReconciliationReport(
                rs.getObject("snapshot_at", OffsetDateTime.class).toInstant(),
                rs.getLong("accounts"), rs.getLong("transactions"), java.util.List.of()));
        var findings = jdbc.query("""
                WITH derived AS (
                    SELECT a.id, a.currency_code, a.account_type,
                        coalesce(sum(CASE WHEN j.state='POSTED' THEN
                            CASE WHEN (a.account_type='SYSTEM_RESERVE' AND p.direction='DEBIT')
                                      OR (a.account_type='USER_LIABILITY' AND p.direction='CREDIT')
                                 THEN p.amount_minor::numeric ELSE -p.amount_minor::numeric END
                            ELSE 0::numeric END),0) AS balance
                    FROM account a LEFT JOIN posting p ON p.account_id=a.id
                    LEFT JOIN journal j ON j.id=p.journal_id
                    GROUP BY a.id, a.currency_code, a.account_type
                ), totals AS (
                    SELECT c.currency_code,
                           count(d.id) FILTER (WHERE d.account_type='SYSTEM_RESERVE') AS reserves,
                           coalesce(sum(d.balance) FILTER (WHERE d.account_type='SYSTEM_RESERVE'),0) AS reserve,
                           coalesce(sum(d.balance) FILTER (WHERE d.account_type='USER_LIABILITY'),0) AS claims
                    FROM ledger_currency c LEFT JOIN derived d ON d.currency_code=c.currency_code
                    GROUP BY c.currency_code
                ), templates AS (
                    SELECT j.id, j.transaction_id, j.currency_code, j.state, j.posted_at,
                           t.id AS tx_id, t.currency_code AS tx_currency,
                           count(p.id) AS entries,
                           coalesce(sum(p.amount_minor::numeric) FILTER (WHERE p.direction='DEBIT'),0) AS debits,
                           coalesce(sum(p.amount_minor::numeric) FILTER (WHERE p.direction='CREDIT'),0) AS credits,
                           count(p.id) FILTER (WHERE p.account_id=t.source_account_id AND p.direction='DEBIT'
                               AND p.amount_minor=t.amount_minor AND p.currency_code=t.currency_code) AS source_matches,
                           count(p.id) FILTER (WHERE p.account_id=t.destination_account_id AND p.direction='CREDIT'
                               AND p.amount_minor=t.amount_minor AND p.currency_code=t.currency_code) AS dest_matches
                    FROM journal j LEFT JOIN financial_transaction t ON t.id=j.transaction_id
                    LEFT JOIN posting p ON p.journal_id=j.id
                    GROUP BY j.id,j.transaction_id,j.currency_code,j.state,j.posted_at,t.id,t.currency_code
                ), findings AS (
                    SELECT 'PROJECTION_MISMATCH' AS code, coalesce(d.id,b.account_id)::text AS subject,
                        CASE WHEN d.id IS NULL THEN 'no orphan projection'
                             ELSE d.currency_code || ':' || d.balance::text END AS expected,
                        CASE WHEN b.account_id IS NULL THEN 'missing projection'
                             ELSE b.currency_code || ':' || b.normal_balance_minor::text END AS actual
                    FROM derived d FULL JOIN account_balance b ON b.account_id=d.id
                    WHERE d.id IS NULL OR b.account_id IS NULL OR d.currency_code IS DISTINCT FROM b.currency_code
                       OR d.balance IS DISTINCT FROM b.normal_balance_minor::numeric
                       OR d.balance NOT BETWEEN 0 AND 1000000000000000
                    UNION ALL
                    SELECT 'RESERVE_MISMATCH', currency_code, 'one reserve; claims=' || claims::text,
                        'reserves=' || reserves::text || '; reserve=' || reserve::text
                    FROM totals WHERE reserves<>1 OR reserve<>claims
                    UNION ALL
                    SELECT 'JOURNAL_LINK', t.id::text, 'one posted journal',
                        'posted journals=' || (count(j.id) FILTER (WHERE j.state='POSTED'))::text
                    FROM financial_transaction t LEFT JOIN journal j ON j.transaction_id=t.id
                    GROUP BY t.id HAVING count(j.id)<>1 OR count(j.id) FILTER (WHERE j.state='POSTED')<>1
                    UNION ALL
                    SELECT 'JOURNAL_TEMPLATE', id::text,
                        'posted; matching currency; 2 exact balanced postings',
                        'state=' || state || '; entries=' || entries || '; debits=' || debits || '; credits=' || credits
                        || '; source matches=' || source_matches || '; destination matches=' || dest_matches
                    FROM templates WHERE tx_id IS NULL OR state<>'POSTED' OR posted_at IS NULL
                        OR currency_code IS DISTINCT FROM tx_currency OR entries<>2 OR debits<>credits
                        OR source_matches<>1 OR dest_matches<>1
                    UNION ALL
                    SELECT 'TRANSACTION_TEMPLATE', t.id::text, 'valid amount, currency and account types',
                        t.kind || '; source=' || coalesce(s.account_type,'missing') || '; destination='
                        || coalesce(d.account_type,'missing') || '; amount=' || t.amount_minor || '; currency=' || t.currency_code
                    FROM financial_transaction t LEFT JOIN account s ON s.id=t.source_account_id
                    LEFT JOIN account d ON d.id=t.destination_account_id
                    WHERE t.currency_code<>'INR' OR t.amount_minor NOT BETWEEN 1 AND 1000000000000
                       OR t.source_account_id=t.destination_account_id
                       OR s.currency_code IS DISTINCT FROM t.currency_code OR d.currency_code IS DISTINCT FROM t.currency_code
                       OR d.account_type IS DISTINCT FROM 'USER_LIABILITY'
                       OR (t.kind='FUND' AND s.account_type IS DISTINCT FROM 'SYSTEM_RESERVE')
                       OR (t.kind IN ('TRANSFER','REVERSAL') AND s.account_type IS DISTINCT FROM 'USER_LIABILITY')
                       OR t.kind NOT IN ('FUND','TRANSFER','REVERSAL')
                    UNION ALL
                    SELECT 'REVERSAL_LINK', t.id::text, 'one exact compensation of posted transfer',
                        coalesce(t.reversal_of::text,'missing original')
                    FROM financial_transaction t LEFT JOIN financial_transaction o ON o.id=t.reversal_of
                    LEFT JOIN journal oj ON oj.transaction_id=o.id AND oj.state='POSTED'
                    WHERE (t.kind='REVERSAL' AND (o.kind IS DISTINCT FROM 'TRANSFER' OR oj.id IS NULL
                       OR o.source_account_id IS DISTINCT FROM t.destination_account_id
                       OR o.destination_account_id IS DISTINCT FROM t.source_account_id
                       OR o.currency_code IS DISTINCT FROM t.currency_code OR o.amount_minor IS DISTINCT FROM t.amount_minor))
                       OR (t.kind<>'REVERSAL' AND t.reversal_of IS NOT NULL)
                    UNION ALL
                    SELECT 'REVERSAL_LINK', reversal_of::text, 'one compensation',
                        count(*)::text || ' compensations'
                    FROM financial_transaction WHERE reversal_of IS NOT NULL GROUP BY reversal_of HAVING count(*)>1
                    UNION ALL
                    SELECT 'IDEMPOTENCY_OUTCOME', coalesce(r.transaction_id::text,r.actor_id::text),
                        'terminal outcome with matching immutable facts',
                        r.operation || ':' || r.status || ':' || coalesce(r.rejection_code,'no rejection')
                    FROM idempotency_record r LEFT JOIN financial_transaction t ON t.id=r.transaction_id
                    LEFT JOIN journal j ON j.transaction_id=t.id AND j.state='POSTED'
                    WHERE r.completed_at IS NULL OR r.status NOT IN ('SUCCEEDED','REJECTED')
                       OR (r.status='SUCCEEDED' AND (r.rejection_code IS NOT NULL OR j.id IS NULL
                           OR t.actor_id IS DISTINCT FROM r.actor_id OR t.kind IS DISTINCT FROM r.operation
                           OR r.request_hash IS DISTINCT FROM sha256(convert_to('v1|' || t.kind || '|' || t.actor_id::text
                               || '|' || t.source_account_id::text || '|' || t.destination_account_id::text
                               || '|' || t.currency_code || '|' || t.amount_minor::text
                               || CASE WHEN t.kind='REVERSAL' THEN '|' || t.reversal_of::text ELSE '' END,'UTF8'))))
                       OR (r.status='REJECTED' AND (r.transaction_id IS NOT NULL OR r.rejection_code IS NULL
                           OR NOT (r.rejection_code='BALANCE_LIMIT'
                               OR (r.rejection_code='INSUFFICIENT_FUNDS' AND r.operation IN ('TRANSFER','REVERSAL'))
                               OR (r.rejection_code='ALREADY_REVERSED' AND r.operation='REVERSAL'))))
                )
                SELECT code, subject, expected, actual FROM findings ORDER BY code, subject, actual
                """, (rs, n) -> new ReconciliationReport.Discrepancy(
                ReconciliationReport.Code.valueOf(rs.getString("code")), rs.getString("subject"),
                rs.getString("expected"), rs.getString("actual")));
        return new ReconciliationReport(summary.snapshotAt(), summary.accountsChecked(), summary.transactionsChecked(), findings);
    }
}
