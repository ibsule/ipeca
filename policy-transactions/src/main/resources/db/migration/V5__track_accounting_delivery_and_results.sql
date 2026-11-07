ALTER TABLE policy_transactions.accounting_outbox
    ADD COLUMN attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    ADD COLUMN next_attempt_at timestamptz NOT NULL DEFAULT now();

DROP INDEX policy_transactions.accounting_outbox_unpublished;
CREATE INDEX accounting_outbox_unpublished
    ON policy_transactions.accounting_outbox (next_attempt_at, created_at, event_id)
    WHERE published_at IS NULL;

CREATE TABLE policy_transactions.accounting_result_inbox (
    event_id uuid PRIMARY KEY,
    operation_id uuid NOT NULL UNIQUE REFERENCES policy_transactions.policy_operations,
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    received_at timestamptz NOT NULL DEFAULT now()
);

GRANT UPDATE (attempts, next_attempt_at, published_at)
    ON policy_transactions.accounting_outbox TO ipeca_policy_app;
GRANT SELECT, INSERT ON policy_transactions.accounting_result_inbox TO ipeca_policy_app;
GRANT UPDATE (status) ON policy_transactions.policy_operations TO ipeca_policy_app;
GRANT UPDATE (authoritative_version) ON policy_transactions.policies TO ipeca_policy_app;
