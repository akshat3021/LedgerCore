-- Extend immutable transactions with a unique link to the original transfer.
-- Existing FUND/TRANSFER rows and their v1 fingerprints remain unchanged.
ALTER TABLE financial_transaction DROP CONSTRAINT financial_transaction_kind_check;
ALTER TABLE financial_transaction ADD CONSTRAINT financial_transaction_kind_check
    CHECK (kind IN ('FUND', 'TRANSFER', 'REVERSAL'));
ALTER TABLE financial_transaction ADD COLUMN reversal_of UUID REFERENCES financial_transaction(id);
ALTER TABLE financial_transaction ADD CONSTRAINT financial_transaction_reversal_unique UNIQUE (reversal_of);
ALTER TABLE financial_transaction ADD CONSTRAINT financial_transaction_reversal_shape
    CHECK ((kind = 'REVERSAL') = (reversal_of IS NOT NULL) AND reversal_of IS DISTINCT FROM id);

ALTER TABLE idempotency_record DROP CONSTRAINT idempotency_record_operation_check;
ALTER TABLE idempotency_record ADD CONSTRAINT idempotency_record_operation_check
    CHECK (operation IN ('FUND', 'TRANSFER', 'REVERSAL'));
ALTER TABLE idempotency_record DROP CONSTRAINT idempotency_record_check;
ALTER TABLE idempotency_record ADD CONSTRAINT idempotency_record_outcome_check CHECK (
    (status = 'PENDING' AND transaction_id IS NULL AND rejection_code IS NULL AND completed_at IS NULL)
    OR (status = 'SUCCEEDED' AND transaction_id IS NOT NULL AND rejection_code IS NULL AND completed_at IS NOT NULL)
    OR (status = 'REJECTED' AND transaction_id IS NULL AND rejection_code IS NOT NULL AND completed_at IS NOT NULL
        AND (rejection_code = 'BALANCE_LIMIT'
             OR (rejection_code = 'INSUFFICIENT_FUNDS' AND operation IN ('TRANSFER', 'REVERSAL'))
             OR (rejection_code = 'ALREADY_REVERSED' AND operation = 'REVERSAL')))
);

-- For REVERSAL only, append the original transaction UUID to the v1 hash.
-- This distinguishes two distinct original transfers of otherwise identical facts.
CREATE OR REPLACE FUNCTION ledger_guard_idempotency() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'PENDING' THEN
            RAISE EXCEPTION 'ledger: idempotency claim must start pending' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF OLD.status <> 'PENDING' OR NEW.status NOT IN ('SUCCEEDED', 'REJECTED')
        OR NEW.actor_id IS DISTINCT FROM OLD.actor_id
        OR NEW.operation IS DISTINCT FROM OLD.operation
        OR NEW.request_key IS DISTINCT FROM OLD.request_key
        OR NEW.request_hash IS DISTINCT FROM OLD.request_hash
        OR NEW.created_at IS DISTINCT FROM OLD.created_at
        OR NEW.completed_at IS DISTINCT FROM OLD.completed_at THEN
        RAISE EXCEPTION 'ledger: idempotency claim identity and terminal outcome are immutable' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'SUCCEEDED' AND NOT EXISTS (
        SELECT 1 FROM public.financial_transaction tx
        JOIN public.journal j ON j.transaction_id = tx.id AND j.state = 'POSTED'
        WHERE tx.id = NEW.transaction_id AND tx.actor_id = NEW.actor_id AND tx.kind = NEW.operation
          AND NEW.request_hash = sha256(convert_to('v1|' || tx.kind || '|' || tx.actor_id::text || '|'
              || tx.source_account_id::text || '|' || tx.destination_account_id::text || '|'
              || tx.currency_code || '|' || tx.amount_minor::text
              || CASE WHEN tx.kind = 'REVERSAL' THEN '|' || tx.reversal_of::text ELSE '' END, 'UTF8'))
    ) THEN
        RAISE EXCEPTION 'ledger: idempotency success must match a sealed transaction and fingerprint' USING ERRCODE = '23514';
    END IF;
    NEW.completed_at := clock_timestamp();
    RETURN NEW;
END;
$$;

-- Reuse the same trusted seal and projection writer; keep canonical account locks.
CREATE OR REPLACE FUNCTION ledger_validate_seal() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
DECLARE
    tx public.financial_transaction%ROWTYPE;
    original public.financial_transaction%ROWTYPE;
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
    -- The original is immutable; a unique reversal_of index serializes
    -- competing reversal inserts. Check exact compensation before sealing.
    IF tx.kind = 'REVERSAL' THEN
        SELECT t.* INTO original FROM public.financial_transaction t
            JOIN public.journal j ON j.transaction_id = t.id AND j.state = 'POSTED'
            WHERE t.id = tx.reversal_of AND t.kind = 'TRANSFER';
        IF NOT FOUND OR original.source_account_id <> tx.destination_account_id
            OR original.destination_account_id <> tx.source_account_id
            OR original.currency_code <> tx.currency_code OR original.amount_minor <> tx.amount_minor THEN
            RAISE EXCEPTION 'ledger: reversal must exactly compensate a posted transfer' USING ERRCODE = '23514';
        END IF;
    END IF;
    PERFORM id FROM public.account
        WHERE id IN (tx.source_account_id, tx.destination_account_id)
        ORDER BY id FOR NO KEY UPDATE;
    SELECT account_type INTO STRICT source_type FROM public.account WHERE id = tx.source_account_id;
    SELECT account_type INTO STRICT destination_type FROM public.account WHERE id = tx.destination_account_id;

    IF destination_type <> 'USER_LIABILITY'
        OR (tx.kind = 'FUND' AND source_type <> 'SYSTEM_RESERVE')
        OR (tx.kind IN ('TRANSFER', 'REVERSAL') AND source_type <> 'USER_LIABILITY')
        OR tx.kind NOT IN ('FUND', 'TRANSFER', 'REVERSAL') THEN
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
    IF tx.kind IN ('TRANSFER', 'REVERSAL') AND source_balance < tx.amount_minor THEN
        RAISE EXCEPTION 'ledger: insufficient funds' USING ERRCODE = 'P2001';
    END IF;
    IF destination_balance > 1000000000000000 - tx.amount_minor
        OR (tx.kind = 'FUND' AND source_balance > 1000000000000000 - tx.amount_minor) THEN
        RAISE EXCEPTION 'ledger: balance limit exceeded' USING ERRCODE = 'P2002';
    END IF;
    NEW.posted_at := clock_timestamp();
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION ledger_apply_projection() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
DECLARE
    tx public.financial_transaction%ROWTYPE;
    updated_count INTEGER;
BEGIN
    SELECT * INTO STRICT tx FROM public.financial_transaction WHERE id = NEW.transaction_id;
    UPDATE public.account_balance
       SET normal_balance_minor = normal_balance_minor +
           CASE WHEN tx.kind IN ('TRANSFER', 'REVERSAL') AND account_id = tx.source_account_id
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
