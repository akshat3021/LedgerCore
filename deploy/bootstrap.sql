-- Executed by the official PostgreSQL image only on an empty dedicated volume.
\set ON_ERROR_STOP on
\getenv migrator_password DEMO_MIGRATOR_PASSWORD
\getenv runtime_password DEMO_RUNTIME_PASSWORD
BEGIN;
CREATE ROLE ledgercore_migrator LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOINHERIT PASSWORD :'migrator_password';
CREATE ROLE ledgercore_runtime LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOINHERIT PASSWORD :'runtime_password';
ALTER DATABASE ledgercore_demo OWNER TO ledgercore_migrator;
REVOKE ALL ON DATABASE ledgercore_demo FROM PUBLIC;
GRANT CONNECT ON DATABASE ledgercore_demo TO ledgercore_runtime;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
COMMIT;
