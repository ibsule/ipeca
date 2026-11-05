#!/bin/sh
set -eu

IPECA_MIGRATOR_PASSWORD="$(cat /run/secrets/policy_db_migrator)"
IPECA_RUNTIME_PASSWORD="$(cat /run/secrets/policy_db_runtime)"
export IPECA_MIGRATOR_PASSWORD IPECA_RUNTIME_PASSWORD

psql -X --set=ON_ERROR_STOP=1 \
    --username "$POSTGRES_USER" \
    --dbname "$POSTGRES_DB" <<'SQL'
\getenv migrator_password IPECA_MIGRATOR_PASSWORD
\getenv runtime_password IPECA_RUNTIME_PASSWORD

BEGIN;

CREATE ROLE ipeca_policy_migrator LOGIN PASSWORD :'migrator_password';
CREATE ROLE ipeca_policy_app LOGIN PASSWORD :'runtime_password';

REVOKE ALL ON DATABASE ipeca_policy_transactions FROM PUBLIC;
GRANT CONNECT ON DATABASE ipeca_policy_transactions
    TO ipeca_policy_migrator, ipeca_policy_app;

REVOKE CREATE ON SCHEMA public FROM PUBLIC;
CREATE SCHEMA policy_transactions AUTHORIZATION ipeca_policy_migrator;
GRANT USAGE ON SCHEMA policy_transactions TO ipeca_policy_app;

ALTER ROLE ipeca_policy_migrator IN DATABASE ipeca_policy_transactions
    SET search_path TO policy_transactions;
ALTER ROLE ipeca_policy_app IN DATABASE ipeca_policy_transactions
    SET search_path TO policy_transactions;

COMMIT;
SQL