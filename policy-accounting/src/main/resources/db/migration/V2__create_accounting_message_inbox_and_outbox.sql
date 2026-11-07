CREATE TABLE policy_accounting.posting_inbox (
    event_id uuid PRIMARY KEY,
    operation_id uuid NOT NULL UNIQUE,
    policy_id uuid NOT NULL,
    policy_version bigint NOT NULL CHECK (policy_version > 0),
    posted boolean NOT NULL,
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object')
);

CREATE UNIQUE INDEX posting_inbox_policy_sequence
    ON policy_accounting.posting_inbox (policy_id, policy_version) WHERE posted;

CREATE TABLE policy_accounting.result_outbox (
    event_id uuid PRIMARY KEY,
    operation_id uuid NOT NULL UNIQUE REFERENCES policy_accounting.posting_inbox (operation_id),
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    created_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz,
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX result_outbox_unpublished
    ON policy_accounting.result_outbox (next_attempt_at, created_at, event_id)
    WHERE published_at IS NULL;

GRANT SELECT, INSERT ON policy_accounting.posting_inbox, policy_accounting.result_outbox
    TO ipeca_accounting_app;
GRANT UPDATE (attempts, next_attempt_at, published_at) ON policy_accounting.result_outbox
    TO ipeca_accounting_app;
