-- Phase 0: only immutable-by-policy reference data; account and ledger tables follow in Phase 1.
CREATE TABLE ledger_currency (
    currency_code VARCHAR(3) PRIMARY KEY,
    minor_unit_scale SMALLINT NOT NULL,
    CONSTRAINT ck_ledger_currency_single CHECK (currency_code = 'INR'),
    CONSTRAINT ck_ledger_currency_scale CHECK (minor_unit_scale = 2)
);

INSERT INTO ledger_currency (currency_code, minor_unit_scale) VALUES ('INR', 2);
