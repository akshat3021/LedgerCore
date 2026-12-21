-- Optional: connect AS ledgercore_runtime to the dedicated ledgercore_test DB
-- after applying runtime-grants.sql as the migration owner.
-- Commits one simulated funding entry; never run against a development/live DB.
BEGIN;
DO $$
DECLARE
    reserve CONSTANT UUID := '00000000-0000-0000-0000-000000000001';
    actor CONSTANT UUID := '00000000-0000-0000-0000-000000000002';
    user_account UUID := gen_random_uuid();
    tx UUID := gen_random_uuid();
    j UUID := gen_random_uuid();
    projected BIGINT;
BEGIN
    IF current_database() <> 'ledgercore_test' OR current_user <> 'ledgercore_runtime' THEN
        RAISE EXCEPTION 'requires dedicated ledgercore_test database and runtime role';
    END IF;
    INSERT INTO account(id,currency_code,account_type,owner_id)
        VALUES (user_account,'INR','USER_LIABILITY',gen_random_uuid());
    INSERT INTO financial_transaction(id,kind,currency_code,amount_minor,source_account_id,destination_account_id,actor_id)
        VALUES (tx,'FUND','INR',123,reserve,user_account,actor);
    INSERT INTO journal(id,transaction_id,currency_code) VALUES (j,tx,'INR');
    INSERT INTO posting(id,journal_id,account_id,currency_code,direction,amount_minor)
        VALUES (gen_random_uuid(),j,reserve,'INR','DEBIT',123),
               (gen_random_uuid(),j,user_account,'INR','CREDIT',123);
    UPDATE journal SET state='POSTED' WHERE id=j;
    SELECT normal_balance_minor INTO STRICT projected FROM account_balance WHERE account_id=user_account;
    IF projected <> 123 THEN RAISE EXCEPTION 'incorrect runtime projection'; END IF;

    BEGIN
        UPDATE account_balance SET normal_balance_minor=999 WHERE account_id=user_account;
        RAISE EXCEPTION 'runtime unexpectedly allowed to modify projection';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        DELETE FROM posting WHERE journal_id=j;
        RAISE EXCEPTION 'runtime unexpectedly allowed to delete history';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        UPDATE journal SET posted_at=CURRENT_TIMESTAMP WHERE id=j;
        RAISE EXCEPTION 'runtime unexpectedly allowed to edit journal timestamp';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        TRUNCATE posting;
        RAISE EXCEPTION 'runtime unexpectedly allowed to truncate history';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        ALTER TABLE posting ADD COLUMN forbidden_test_column INTEGER;
        RAISE EXCEPTION 'runtime unexpectedly allowed to alter schema';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        UPDATE idempotency_record SET request_hash=decode(repeat('00',32),'hex') WHERE FALSE;
        RAISE EXCEPTION 'runtime unexpectedly allowed to edit a request fingerprint';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        DELETE FROM idempotency_record WHERE FALSE;
        RAISE EXCEPTION 'runtime unexpectedly allowed to delete idempotency history';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        TRUNCATE idempotency_record;
        RAISE EXCEPTION 'runtime unexpectedly allowed to truncate idempotency history';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        UPDATE financial_transaction SET reversal_of=NULL WHERE FALSE;
        RAISE EXCEPTION 'runtime unexpectedly allowed to edit reversal link';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    PERFORM id FROM api_principal LIMIT 1;
    BEGIN
        INSERT INTO api_principal(id,role,token_hash) VALUES (gen_random_uuid(),'ADMIN',decode(repeat('ab',32),'hex'));
        RAISE EXCEPTION 'runtime unexpectedly allowed to provision credentials';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        UPDATE api_principal SET role='ADMIN', enabled=true WHERE FALSE;
        RAISE EXCEPTION 'runtime unexpectedly allowed to grant admin';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        DELETE FROM api_principal WHERE FALSE;
        RAISE EXCEPTION 'runtime unexpectedly allowed to delete principals';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    IF NOT EXISTS (SELECT 1 FROM outbox_event WHERE event_id=tx AND state='PENDING') THEN
        RAISE EXCEPTION 'sealed funding did not enqueue outbox event';
    END IF;
    BEGIN
        INSERT INTO outbox_event(event_id,occurred_at) VALUES (gen_random_uuid(),clock_timestamp());
        RAISE EXCEPTION 'runtime unexpectedly allowed to fabricate event';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        UPDATE outbox_event SET occurred_at=clock_timestamp() WHERE FALSE;
        RAISE EXCEPTION 'runtime unexpectedly allowed to edit event identity';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        DELETE FROM outbox_event WHERE FALSE;
        RAISE EXCEPTION 'runtime unexpectedly allowed to delete events';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        UPDATE outbox_receipt SET received_at=clock_timestamp() WHERE FALSE;
        RAISE EXCEPTION 'runtime unexpectedly allowed to edit receipts';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        DELETE FROM outbox_receipt WHERE FALSE;
        RAISE EXCEPTION 'runtime unexpectedly allowed to delete receipts';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        TRUNCATE outbox_event, outbox_receipt;
        RAISE EXCEPTION 'runtime unexpectedly allowed to truncate outbox';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    RAISE NOTICE 'runtime funding and atomic event, credential lookup and eighteen privilege denials passed';
END;
$$;
COMMIT;
