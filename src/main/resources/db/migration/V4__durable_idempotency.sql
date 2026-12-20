-- A claim and its terminal outcome commit with the ledger transaction, or not at all.
CREATE TABLE idempotency_record (
    actor_id UUID NOT NULL,
    operation VARCHAR(12) NOT NULL CHECK (operation IN ('FUND', 'TRANSFER')),
    request_key VARCHAR(128) COLLATE "C" NOT NULL CHECK (request_key ~ '^[A-Za-z0-9._:-]{1,128}$'),
    request_hash BYTEA NOT NULL CHECK (octet_length(request_hash) = 32),
    status VARCHAR(12) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SUCCEEDED', 'REJECTED')),
    transaction_id UUID UNIQUE REFERENCES financial_transaction(id),
    rejection_code VARCHAR(24),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    PRIMARY KEY (actor_id, operation, request_key),
    CHECK (
        (status = 'PENDING' AND transaction_id IS NULL AND rejection_code IS NULL AND completed_at IS NULL)
        OR (status = 'SUCCEEDED' AND transaction_id IS NOT NULL AND rejection_code IS NULL AND completed_at IS NOT NULL)
        OR (status = 'REJECTED' AND transaction_id IS NULL AND rejection_code IS NOT NULL AND completed_at IS NOT NULL
            AND (rejection_code = 'BALANCE_LIMIT' OR (rejection_code = 'INSUFFICIENT_FUNDS' AND operation = 'TRANSFER')))
    )
);

-- The fingerprint is the SHA-256 of the versioned canonical request. Check a
-- success link against immutable ledger facts, not merely a transaction UUID.
CREATE FUNCTION ledger_guard_idempotency() RETURNS TRIGGER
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
              || tx.currency_code || '|' || tx.amount_minor::text, 'UTF8'))
    ) THEN
        RAISE EXCEPTION 'ledger: idempotency success must match a sealed transaction and fingerprint' USING ERRCODE = '23514';
    END IF;
    NEW.completed_at := clock_timestamp();
    RETURN NEW;
END;
$$;
CREATE TRIGGER idempotency_guard BEFORE INSERT OR UPDATE ON idempotency_record
FOR EACH ROW EXECUTE FUNCTION ledger_guard_idempotency();

CREATE FUNCTION ledger_require_completed_claim() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM public.idempotency_record
        WHERE actor_id = NEW.actor_id AND operation = NEW.operation AND request_key = NEW.request_key
          AND status IN ('SUCCEEDED', 'REJECTED')) THEN
        RAISE EXCEPTION 'ledger: idempotency claim must have a terminal outcome at commit' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER idempotency_requires_completion
AFTER INSERT ON idempotency_record DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW EXECUTE FUNCTION ledger_require_completed_claim();

CREATE TRIGGER idempotency_no_delete BEFORE DELETE ON idempotency_record
FOR EACH ROW EXECUTE FUNCTION ledger_reject_mutation();
CREATE TRIGGER idempotency_no_truncate BEFORE TRUNCATE ON idempotency_record
FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_mutation();

-- Give the deliberate balance-cap rejection its own SQLSTATE. No accounting
-- or locking rules change; other constraint failures must roll back the claim.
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
        RAISE EXCEPTION 'ledger: balance limit exceeded' USING ERRCODE = 'P2002';
    END IF;
    NEW.posted_at := clock_timestamp();
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION ledger_validate_seal() FROM PUBLIC;
