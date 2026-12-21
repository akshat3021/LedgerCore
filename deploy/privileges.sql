-- Read-only checks for the fresh dedicated deployment role.
DO $$
BEGIN
    IF current_database() <> 'ledgercore_demo' OR current_user <> 'ledgercore_runtime'
       OR EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user
                  AND (rolsuper OR rolcreaterole OR rolcreatedb OR rolreplication))
       OR EXISTS (SELECT 1 FROM pg_auth_members WHERE member = current_user::regrole)
       OR has_database_privilege(current_user, current_database(), 'CREATE,TEMP')
       OR has_schema_privilege(current_user, 'public', 'CREATE')
       OR has_table_privilege(current_user, 'account_balance', 'UPDATE')
       OR has_column_privilege(current_user, 'account_balance', 'normal_balance_minor', 'UPDATE')
       OR has_table_privilege(current_user, 'financial_transaction', 'DELETE,TRUNCATE')
       OR has_table_privilege(current_user, 'api_principal', 'INSERT,UPDATE,DELETE')
       OR has_column_privilege(current_user, 'api_principal', 'token_hash', 'UPDATE')
       OR has_table_privilege(current_user, 'flyway_schema_history', 'SELECT,INSERT,UPDATE,DELETE')
       OR has_table_privilege(current_user, 'outbox_event', 'INSERT,DELETE,TRUNCATE')
       OR has_column_privilege(current_user, 'outbox_event', 'event_id', 'UPDATE')
       OR NOT has_column_privilege(current_user, 'journal', 'state', 'UPDATE')
       OR NOT has_column_privilege(current_user, 'outbox_receipt', 'event_id', 'INSERT')
    THEN
        RAISE EXCEPTION 'Unexpected deployment role privileges';
    END IF;
    BEGIN
        UPDATE account_balance SET normal_balance_minor = 0 WHERE false;
        RAISE EXCEPTION 'Projection write unexpectedly allowed';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
END $$;
