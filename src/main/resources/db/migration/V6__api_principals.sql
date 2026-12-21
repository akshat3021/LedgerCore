-- Independently provisioned API identities. Legacy ledger actor/owner UUIDs
-- remain valid; the HTTP boundary resolves the actor from a credential.
CREATE TABLE api_principal (
    id UUID PRIMARY KEY,
    role VARCHAR(5) NOT NULL CHECK (role IN ('USER','ADMIN')),
    token_hash BYTEA NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    enabled BOOLEAN NOT NULL DEFAULT TRUE
);
