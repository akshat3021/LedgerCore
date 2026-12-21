-- One event per sealed financial transaction. Its stable ID is the transaction UUID.
-- The payload is a reference to immutable journal/transaction facts; no secrets.
CREATE TABLE outbox_event (
    event_id UUID PRIMARY KEY REFERENCES financial_transaction(id),
    occurred_at TIMESTAMPTZ NOT NULL,
    queued_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    state TEXT NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','IN_FLIGHT','DELIVERED','DEAD')),
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5),
    available_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    lease_token UUID,
    lease_until TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    last_error TEXT CHECK (last_error IN ('DELIVERY_FAILED','LEASE_EXHAUSTED')),
    CHECK ((state = 'IN_FLIGHT') = (lease_token IS NOT NULL AND lease_until IS NOT NULL)),
    CHECK (state = 'IN_FLIGHT' OR (lease_token IS NULL AND lease_until IS NULL)),
    CHECK ((state IN ('DELIVERED','DEAD')) = (finished_at IS NOT NULL)),
    CHECK (state <> 'PENDING' OR attempts < 5),
    CHECK (state = 'PENDING' OR attempts > 0),
    CHECK (state <> 'DEAD' OR (attempts = 5 AND last_error IS NOT NULL)),
    CHECK (state <> 'DELIVERED' OR last_error IS NULL)
);

-- Durable local consumer receipt. The event ID is the deduplication key.
CREATE TABLE outbox_receipt (
    event_id UUID PRIMARY KEY REFERENCES outbox_event(event_id),
    received_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX outbox_pending_due ON outbox_event(available_at,event_id) WHERE state='PENDING';
CREATE INDEX outbox_expired_lease ON outbox_event(lease_until,event_id) WHERE state='IN_FLIGHT';

-- Reconstruct events for every historical posted journal once during the migration.
-- queued_at/available_at reflect migration time; occurred_at remains the seal time.
INSERT INTO outbox_event(event_id,occurred_at)
SELECT transaction_id,posted_at FROM journal WHERE state='POSTED';

CREATE FUNCTION ledger_enqueue_posted_event() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
BEGIN
    INSERT INTO public.outbox_event(event_id,occurred_at)
    VALUES (NEW.transaction_id,NEW.posted_at);
    RETURN NEW;
END;
$$;
CREATE TRIGGER journal_enqueue_event AFTER UPDATE ON journal
FOR EACH ROW WHEN (OLD.state='DRAFT' AND NEW.state='POSTED')
EXECUTE FUNCTION ledger_enqueue_posted_event();
REVOKE ALL ON FUNCTION ledger_enqueue_posted_event() FROM PUBLIC;

-- State machine writes are intentionally separate from ledger history.
-- Guard immutable identity and terminal rows even for accidental owner DML.
CREATE FUNCTION outbox_guard_update() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    IF NEW.event_id IS DISTINCT FROM OLD.event_id
       OR NEW.occurred_at IS DISTINCT FROM OLD.occurred_at
       OR NEW.queued_at IS DISTINCT FROM OLD.queued_at
       OR OLD.state IN ('DELIVERED','DEAD')
       OR NEW.attempts < OLD.attempts THEN
        RAISE EXCEPTION 'outbox: immutable event history' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER outbox_guard BEFORE UPDATE ON outbox_event
FOR EACH ROW EXECUTE FUNCTION outbox_guard_update();
CREATE TRIGGER outbox_no_delete BEFORE DELETE ON outbox_event
FOR EACH ROW EXECUTE FUNCTION ledger_reject_mutation();
CREATE TRIGGER outbox_no_truncate BEFORE TRUNCATE ON outbox_event
FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_mutation();
CREATE TRIGGER outbox_receipt_immutable BEFORE UPDATE OR DELETE ON outbox_receipt
FOR EACH ROW EXECUTE FUNCTION ledger_reject_mutation();
CREATE TRIGGER outbox_receipt_no_truncate BEFORE TRUNCATE ON outbox_receipt
FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_mutation();
