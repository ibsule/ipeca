-- Initializes a fresh local volume. Flyway owns each service's application tables.
\set ON_ERROR_STOP on

CREATE ROLE ipeca_policy_migrator LOGIN PASSWORD 'ipeca-local-migrator';
CREATE ROLE ipeca_policy_app LOGIN PASSWORD 'ipeca-local-app';
CREATE ROLE ipeca_accounting_migrator LOGIN PASSWORD 'ipeca-local-migrator';
CREATE ROLE ipeca_accounting_app LOGIN PASSWORD 'ipeca-local-app';
CREATE ROLE ipeca_keycloak LOGIN PASSWORD 'ipeca-local-keycloak';

CREATE DATABASE ipeca_policy_transactions;
CREATE DATABASE ipeca_policy_accounting;
CREATE DATABASE ipeca_keycloak OWNER ipeca_keycloak;

REVOKE ALL ON DATABASE ipeca_policy_transactions FROM PUBLIC;
GRANT CONNECT ON DATABASE ipeca_policy_transactions TO ipeca_policy_migrator, ipeca_policy_app;
REVOKE ALL ON DATABASE ipeca_policy_accounting FROM PUBLIC;
GRANT CONNECT ON DATABASE ipeca_policy_accounting TO ipeca_accounting_migrator, ipeca_accounting_app;
REVOKE ALL ON DATABASE ipeca_keycloak FROM PUBLIC;
GRANT CONNECT ON DATABASE ipeca_keycloak TO ipeca_keycloak;

\connect ipeca_policy_transactions
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
CREATE SCHEMA policy_transactions AUTHORIZATION ipeca_policy_migrator;
GRANT USAGE ON SCHEMA policy_transactions TO ipeca_policy_app;
ALTER ROLE ipeca_policy_migrator IN DATABASE ipeca_policy_transactions SET search_path TO policy_transactions;
ALTER ROLE ipeca_policy_app IN DATABASE ipeca_policy_transactions SET search_path TO policy_transactions;

\connect ipeca_policy_accounting
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
CREATE SCHEMA policy_accounting AUTHORIZATION ipeca_accounting_migrator;
GRANT USAGE ON SCHEMA policy_accounting TO ipeca_accounting_app;
ALTER ROLE ipeca_accounting_migrator IN DATABASE ipeca_policy_accounting SET search_path TO policy_accounting;
ALTER ROLE ipeca_accounting_app IN DATABASE ipeca_policy_accounting SET search_path TO policy_accounting;
