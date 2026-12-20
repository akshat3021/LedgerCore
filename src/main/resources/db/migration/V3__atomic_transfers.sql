-- Extend the existing seal; V1/V2 and all posted history remain unchanged.
ALTER TABLE financial_transaction DROP CONSTRAINT financial_transaction_kind_check;
ALTER TABLE financial_transaction ADD CONSTRAINT financial_transaction_kind_check
    CHECK (kind IN ('FUND', 'TRANSFER'));

-- Preserve the same trigger bindings, ownership, fixed search path and ACL.
-- All writers lock account IDs in PostgreSQL UUID order before reading balances.
CREATE OR REPLACE FUNCTION ledger_validate_seal() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
DECLARE
    tx public.financial_transaction%ROWTYPE;
    source_type TEXT;
    destination_type TEXT;
    source_balance BIGINT;
    destination_balance BIGINT;
    total_postings BIGINT;
    expected_debit BIGINT;
    expected_credit BIGINT;
BEGIN
    IF OLD.state <> 'DRAFT' OR NEW.state <> 'POSTED'
        OR NEW.id IS DISTINCT FROM OLD.id
        OR NEW.transaction_id IS DISTINCT FROM OLD.transaction_id
        OR NEW.currency_code IS DISTINCT FROM OLD.currency_code
        OR NEW.created_at IS DISTINCT FROM OLD.created_at
        OR NEW.posted_at IS DISTINCT FROM OLD.posted_at THEN
        RAISE EXCEPTION 'ledger: only DRAFT to POSTED transition is permitted' USING ERRCODE = '23514';
    END IF;

    SELECT * INTO STRICT tx FROM public.financial_transaction WHERE id = OLD.transaction_id;
    PERFORM id FROM public.account
        WHERE id IN (tx.source_account_id, tx.destination_account_id)
        ORDER BY id FOR NO KEY UPDATE;
    SELECT account_type INTO STRICT source_type FROM public.account WHERE id = tx.source_account_id;
    SELECT account_type INTO STRICT destination_type FROM public.account WHERE id = tx.destination_account_id;

    IF destination_type <> 'USER_LIABILITY'
        OR (tx.kind = 'FUND' AND source_type <> 'SYSTEM_RESERVE')
        OR (tx.kind = 'TRANSFER' AND source_type <> 'USER_LIABILITY')
        OR tx.kind NOT IN ('FUND', 'TRANSFER') THEN
        RAISE EXCEPTION 'ledger: invalid transaction account types' USING ERRCODE = '23514';
    END IF;

    SELECT count(*),
           count(*) FILTER (WHERE account_id = tx.source_account_id AND direction = 'DEBIT' AND amount_minor = tx.amount_minor),
           count(*) FILTER (WHERE account_id = tx.destination_account_id AND direction = 'CREDIT' AND amount_minor = tx.amount_minor)
      INTO total_postings, expected_debit, expected_credit
      FROM public.posting WHERE journal_id = OLD.id;

    IF total_postings <> 2 OR expected_debit <> 1 OR expected_credit <> 1 THEN
        RAISE EXCEPTION 'ledger: journal does not match the balanced transaction template' USING ERRCODE = '23514';
    END IF;
    -- Both account locks are held, so these reads see the current committed
    -- projection (or this transaction's own writes), never a caller's snapshot.
    SELECT normal_balance_minor INTO STRICT source_balance FROM public.account_balance
        WHERE account_id = tx.source_account_id;
    SELECT normal_balance_minor INTO STRICT destination_balance FROM public.account_balance
        WHERE account_id = tx.destination_account_id;
    IF tx.kind = 'TRANSFER' AND source_balance < tx.amount_minor THEN
        RAISE EXCEPTION 'ledger: insufficient funds' USING ERRCODE = 'P2001';
    END IF;
    IF destination_balance > 1000000000000000 - tx.amount_minor
        OR (tx.kind = 'FUND' AND source_balance > 1000000000000000 - tx.amount_minor) THEN
        RAISE EXCEPTION 'ledger: balance limit exceeded' USING ERRCODE = '23514';
    END IF;
    NEW.posted_at := clock_timestamp();
    RETURN NEW;
END;
$$;

-- Rename rather than create a second projection writer. Existing trigger
-- refers to the same function OID; CREATE OR REPLACE preserves its privileges.
ALTER FUNCTION ledger_apply_funding_projection() RENAME TO ledger_apply_projection;
CREATE OR REPLACE FUNCTION ledger_apply_projection() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
DECLARE
    tx public.financial_transaction%ROWTYPE;
    updated_count INTEGER;
BEGIN
    SELECT * INTO STRICT tx FROM public.financial_transaction WHERE id = NEW.transaction_id;
    UPDATE public.account_balance
       SET normal_balance_minor = normal_balance_minor +
           CASE WHEN tx.kind = 'TRANSFER' AND account_id = tx.source_account_id
                THEN -tx.amount_minor ELSE tx.amount_minor END,
           updated_at = clock_timestamp()
     WHERE account_id IN (tx.source_account_id, tx.destination_account_id);
    GET DIAGNOSTICS updated_count = ROW_COUNT;
    IF updated_count <> 2 THEN
        RAISE EXCEPTION 'ledger: missing balance projection' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION ledger_validate_seal() FROM PUBLIC;
REVOKE ALL ON FUNCTION ledger_apply_projection() FROM PUBLIC;
