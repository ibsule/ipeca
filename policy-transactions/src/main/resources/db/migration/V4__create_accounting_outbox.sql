CREATE TABLE policy_transactions.accounting_outbox (
    event_id uuid PRIMARY KEY,
    operation_id uuid NOT NULL UNIQUE REFERENCES policy_transactions.policy_operations,
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    created_at timestamptz NOT NULL,
    published_at timestamptz
);

CREATE INDEX accounting_outbox_unpublished
    ON policy_transactions.accounting_outbox (created_at, event_id)
    WHERE published_at IS NULL;

-- Carry forward accepted, authenticated requests from before the outbox existed.
WITH pending AS (
    SELECT gen_random_uuid() AS event_id, o.*
    FROM policy_transactions.policy_operations o
    WHERE o.status = 'PENDING_ACCOUNTING'
      AND o.actor_issuer <> '' AND o.actor_subject <> ''
)
INSERT INTO policy_transactions.accounting_outbox (event_id, operation_id, payload, created_at)
SELECT event_id, operation_id, jsonb_build_object(
    'eventId', event_id,
    'type', 'AccountingPostingRequested',
    'schemaVersion', 1,
    'operationId', operation_id,
    'policyId', policy_id,
    'policyVersion', candidate_version,
    'effectiveDate', effective_date,
    'currency', 'NGN',
    'adjustment', adjustment::text,
    'calculationReference', operation_id,
    'correlationId', operation_id
), accepted_at
FROM pending;

GRANT SELECT, INSERT ON policy_transactions.accounting_outbox TO ipeca_policy_app;
