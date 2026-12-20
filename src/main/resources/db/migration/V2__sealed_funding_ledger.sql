-- Phase 1A: only FUND is enabled. No API, transfer, withdrawal, or reversal yet.
-- Application and Flyway share the owner role in development; see docs/DATABASE_ROLES.md.
CREATE TABLE account (
    id UUID PRIMARY KEY,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency(currency_code),
    account_type VARCHAR(20) NOT NULL CHECK (account_type IN ('SYSTEM_RESERVE', 'USER_LIABILITY')),
    owner_id UUID,
    status VARCHAR(12) NOT NULL DEFAULT 'ACTIVE' CHECK (status = 'ACTIVE'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (id, currency_code),
    CHECK ((account_type = 'SYSTEM_RESERVE' AND owner_id IS NULL)
        OR (account_type = 'USER_LIABILITY' AND owner_id IS NOT NULL))
);
CREATE UNIQUE INDEX uq_account_reserve ON account(currency_code) WHERE account_type = 'SYSTEM_RESERVE';

CREATE TABLE account_balance (
    account_id UUID PRIMARY KEY,
    currency_code VARCHAR(3) NOT NULL,
    normal_balance_minor BIGINT NOT NULL DEFAULT 0 CHECK (normal_balance_minor BETWEEN 0 AND 1000000000000000),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (account_id, currency_code) REFERENCES account(id, currency_code)
);

CREATE TABLE financial_transaction (
    id UUID PRIMARY KEY,
    kind VARCHAR(12) NOT NULL CHECK (kind = 'FUND'),
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency(currency_code),
    amount_minor BIGINT NOT NULL CHECK (amount_minor BETWEEN 1 AND 1000000000000),
    source_account_id UUID NOT NULL,
    destination_account_id UUID NOT NULL,
    actor_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (id, currency_code),
    CHECK (source_account_id <> destination_account_id),
    FOREIGN KEY (source_account_id, currency_code) REFERENCES account(id, currency_code),
    FOREIGN KEY (destination_account_id, currency_code) REFERENCES account(id, currency_code)
);

CREATE TABLE journal (
    id UUID PRIMARY KEY,
    transaction_id UUID NOT NULL UNIQUE,
    currency_code VARCHAR(3) NOT NULL,
    state VARCHAR(6) NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'POSTED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    posted_at TIMESTAMPTZ,
    UNIQUE (id, currency_code),
    CHECK ((state = 'DRAFT' AND posted_at IS NULL) OR (state = 'POSTED' AND posted_at IS NOT NULL)),
    FOREIGN KEY (transaction_id, currency_code) REFERENCES financial_transaction(id, currency_code)
);

CREATE TABLE posting (
    id UUID PRIMARY KEY,
    journal_id UUID NOT NULL,
    account_id UUID NOT NULL,
    currency_code VARCHAR(3) NOT NULL,
    direction VARCHAR(6) NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount_minor BIGINT NOT NULL CHECK (amount_minor BETWEEN 1 AND 1000000000000),
    FOREIGN KEY (journal_id, currency_code) REFERENCES journal(id, currency_code),
    FOREIGN KEY (account_id, currency_code) REFERENCES account(id, currency_code),
    UNIQUE (journal_id, account_id, direction)
);
CREATE INDEX ix_posting_account ON posting(account_id);

-- Reject ordinary changes to immutable financial history and reference data.
CREATE FUNCTION ledger_reject_mutation() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    RAISE EXCEPTION 'ledger: % is not permitted on %', TG_OP, TG_TABLE_NAME USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER account_immutable BEFORE UPDATE OR DELETE ON account
FOR EACH ROW EXECUTE FUNCTION ledger_reject_mutation();
CREATE TRIGGER transaction_immutable BEFORE UPDATE OR DELETE ON financial_transaction
FOR EACH ROW EXECUTE FUNCTION ledger_reject_mutation();
CREATE TRIGGER posting_immutable BEFORE UPDATE OR DELETE ON posting
FOR EACH ROW EXECUTE FUNCTION ledger_reject_mutation();
CREATE TRIGGER journal_no_delete BEFORE DELETE ON journal
FOR EACH ROW EXECUTE FUNCTION ledger_reject_mutation();
CREATE TRIGGER currency_immutable BEFORE UPDATE OR DELETE ON ledger_currency
FOR EACH ROW EXECUTE FUNCTION ledger_reject_mutation();

-- Defense in depth against accidental owner-role DML. This is NOT authorization:
-- an owner can create triggers/disable constraints. The runtime role must lack
-- balance-write and DDL privileges. The only supplied nested writers are below.
CREATE FUNCTION ledger_guard_balance() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    IF TG_OP = 'DELETE' OR pg_trigger_depth() < 2 THEN
        RAISE EXCEPTION 'ledger: balance projections are maintained by ledger triggers' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'UPDATE' AND (NEW.account_id IS DISTINCT FROM OLD.account_id
        OR NEW.currency_code IS DISTINCT FROM OLD.currency_code) THEN
        RAISE EXCEPTION 'ledger: balance identity is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER balance_managed BEFORE INSERT OR UPDATE OR DELETE ON account_balance
FOR EACH ROW EXECUTE FUNCTION ledger_guard_balance();

CREATE FUNCTION ledger_initialize_balance() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
BEGIN
    INSERT INTO public.account_balance(account_id, currency_code) VALUES (NEW.id, NEW.currency_code);
    RETURN NEW;
END;
$$;
CREATE TRIGGER account_initialize_balance AFTER INSERT ON account
FOR EACH ROW EXECUTE FUNCTION ledger_initialize_balance();

-- Prevent directly inserted posted journals. A draft exists only within the
-- transaction that constructs it; deferred checks below prohibit draft commits.
CREATE FUNCTION ledger_new_journal() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    IF NEW.state <> 'DRAFT' OR NEW.posted_at IS NOT NULL THEN
        RAISE EXCEPTION 'ledger: new journals must be draft' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER journal_new_draft BEFORE INSERT ON journal
FOR EACH ROW EXECUTE FUNCTION ledger_new_journal();

CREATE FUNCTION ledger_guard_posting() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
DECLARE parent_state TEXT;
BEGIN
    SELECT state INTO parent_state FROM public.journal WHERE id = NEW.journal_id FOR UPDATE;
    IF NOT FOUND OR parent_state <> 'DRAFT' THEN
        RAISE EXCEPTION 'ledger: postings require an existing draft journal' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER posting_only_draft BEFORE INSERT ON posting
FOR EACH ROW EXECUTE FUNCTION ledger_guard_posting();

-- The seal is the only journal state transition. Lock both accounts in
-- PostgreSQL UUID order, using NO KEY UPDATE (compatible with FK KEY SHARE).
-- Validate the exact funding template, not merely equality of debit/credit totals.
CREATE FUNCTION ledger_validate_seal() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
DECLARE
    tx public.financial_transaction%ROWTYPE;
    source_type TEXT;
    destination_type TEXT;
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

    IF tx.kind <> 'FUND' OR source_type <> 'SYSTEM_RESERVE' OR destination_type <> 'USER_LIABILITY' THEN
        RAISE EXCEPTION 'ledger: invalid funding account types' USING ERRCODE = '23514';
    END IF;

    SELECT count(*),
           count(*) FILTER (WHERE account_id = tx.source_account_id AND direction = 'DEBIT' AND amount_minor = tx.amount_minor),
           count(*) FILTER (WHERE account_id = tx.destination_account_id AND direction = 'CREDIT' AND amount_minor = tx.amount_minor)
      INTO total_postings, expected_debit, expected_credit
      FROM public.posting WHERE journal_id = OLD.id;

    IF total_postings <> 2 OR expected_debit <> 1 OR expected_credit <> 1 THEN
        RAISE EXCEPTION 'ledger: journal does not match the balanced funding template' USING ERRCODE = '23514';
    END IF;
    NEW.posted_at := clock_timestamp();
    RETURN NEW;
END;
$$;
CREATE TRIGGER journal_validate_seal BEFORE UPDATE ON journal
FOR EACH ROW EXECUTE FUNCTION ledger_validate_seal();

-- Projection updates occur after the state transition, in the same transaction.
-- Both account rows are already locked by ledger_validate_seal. No lost update:
-- increment the current row, not a balance previously read by the caller.
CREATE FUNCTION ledger_apply_funding_projection() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
DECLARE
    tx public.financial_transaction%ROWTYPE;
    updated_count INTEGER;
BEGIN
    SELECT * INTO STRICT tx FROM public.financial_transaction WHERE id = NEW.transaction_id;
    UPDATE public.account_balance
       SET normal_balance_minor = normal_balance_minor + tx.amount_minor,
           updated_at = clock_timestamp()
     WHERE account_id IN (tx.source_account_id, tx.destination_account_id);
    GET DIAGNOSTICS updated_count = ROW_COUNT;
    IF updated_count <> 2 THEN
        RAISE EXCEPTION 'ledger: missing balance projection' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER journal_apply_projection AFTER UPDATE ON journal
FOR EACH ROW EXECUTE FUNCTION ledger_apply_funding_projection();

-- A transaction and journal must be complete at COMMIT. Query current state,
-- not the INSERT-time NEW snapshot: the journal starts as DRAFT and is sealed later.
CREATE FUNCTION ledger_require_posted_journal() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
DECLARE target_transaction UUID;
BEGIN
    IF TG_TABLE_NAME = 'financial_transaction' THEN
        target_transaction := NEW.id;
    ELSE
        target_transaction := NEW.transaction_id;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.journal WHERE transaction_id = target_transaction AND state = 'POSTED') THEN
        RAISE EXCEPTION 'ledger: transaction must have a posted journal at commit' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER transaction_requires_posted_journal
AFTER INSERT ON financial_transaction DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW EXECUTE FUNCTION ledger_require_posted_journal();
CREATE CONSTRAINT TRIGGER journal_requires_seal
AFTER INSERT ON journal DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW EXECUTE FUNCTION ledger_require_posted_journal();

-- TRUNCATE bypasses row triggers; reject it as well. Owners/superusers can
-- still disable triggers/drop objects, so privilege separation remains required.
CREATE TRIGGER account_no_truncate BEFORE TRUNCATE ON account FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_mutation();
CREATE TRIGGER balance_no_truncate BEFORE TRUNCATE ON account_balance FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_mutation();
CREATE TRIGGER transaction_no_truncate BEFORE TRUNCATE ON financial_transaction FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_mutation();
CREATE TRIGGER journal_no_truncate BEFORE TRUNCATE ON journal FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_mutation();
CREATE TRIGGER posting_no_truncate BEFORE TRUNCATE ON posting FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_mutation();
CREATE TRIGGER currency_no_truncate BEFORE TRUNCATE ON ledger_currency FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_mutation();

-- Derived from posted entries only, never account_balance. Numeric sums avoid
-- intermediate BIGINT accumulation overflow. This is a read-only audit view.
CREATE VIEW ledger_derived_balance AS
SELECT a.id AS account_id, a.currency_code,
       COALESCE(sum(CASE
           WHEN (a.account_type = 'SYSTEM_RESERVE' AND p.direction = 'DEBIT')
             OR (a.account_type = 'USER_LIABILITY' AND p.direction = 'CREDIT') THEN p.amount_minor::NUMERIC
           ELSE -p.amount_minor::NUMERIC END) FILTER (WHERE j.state = 'POSTED'), 0::NUMERIC) AS normal_balance_minor
  FROM account a
  LEFT JOIN posting p ON p.account_id = a.id
  LEFT JOIN journal j ON j.id = p.journal_id
 GROUP BY a.id, a.currency_code;

-- Stable system account; initialized with a zero projection by the trigger.
INSERT INTO account(id, currency_code, account_type, owner_id)
VALUES ('00000000-0000-0000-0000-000000000001', 'INR', 'SYSTEM_RESERVE', NULL);

-- No publicly callable privileged functions. Trigger invocation remains valid.
REVOKE ALL ON FUNCTION ledger_initialize_balance() FROM PUBLIC;
REVOKE ALL ON FUNCTION ledger_guard_posting() FROM PUBLIC;
REVOKE ALL ON FUNCTION ledger_validate_seal() FROM PUBLIC;
REVOKE ALL ON FUNCTION ledger_apply_funding_projection() FROM PUBLIC;
