-- Optional deployment role setup, NOT a Flyway migration.
-- Run as the schema owner in the dedicated LedgerCore database, after V7,
-- only after an administrator creates a separate, non-owner ledgercore_runtime role.
-- Do not run in a shared application database.
BEGIN;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO ledgercore_runtime;
GRANT SELECT ON ledger_currency, account, account_balance, financial_transaction,
    journal, posting, ledger_derived_balance, idempotency_record, api_principal, outbox_event, outbox_receipt TO ledgercore_runtime;
GRANT INSERT (id, currency_code, account_type, owner_id) ON account TO ledgercore_runtime;
GRANT INSERT (id, kind, currency_code, amount_minor, source_account_id, destination_account_id, actor_id, reversal_of)
    ON financial_transaction TO ledgercore_runtime;
GRANT INSERT (id, transaction_id, currency_code) ON journal TO ledgercore_runtime;
GRANT INSERT (id, journal_id, account_id, currency_code, direction, amount_minor)
    ON posting TO ledgercore_runtime;
GRANT UPDATE (state) ON journal TO ledgercore_runtime;
GRANT INSERT (actor_id, operation, request_key, request_hash) ON idempotency_record TO ledgercore_runtime;
GRANT UPDATE (status, transaction_id, rejection_code) ON idempotency_record TO ledgercore_runtime;
GRANT UPDATE (state, attempts, available_at, lease_token, lease_until, finished_at, last_error)
    ON outbox_event TO ledgercore_runtime;
GRANT INSERT (event_id) ON outbox_receipt TO ledgercore_runtime;
-- Projections have no runtime write grants; the trusted trigger functions write them.
-- No UPDATE/DELETE of historical rows, TRUNCATE, DDL, or Flyway history grants.
COMMIT;
