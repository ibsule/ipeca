CREATE TABLE policy_transactions.policies (
    policy_id uuid PRIMARY KEY,
    authoritative_version bigint
);

CREATE TABLE policy_transactions.policy_snapshots (
    policy_id uuid NOT NULL REFERENCES policy_transactions.policies,
    version bigint NOT NULL CHECK (version > 0),
    snapshot jsonb NOT NULL CHECK (jsonb_typeof(snapshot) = 'object'),
    PRIMARY KEY (policy_id, version)
);

ALTER TABLE policy_transactions.policies
    ADD FOREIGN KEY (policy_id, authoritative_version)
        REFERENCES policy_transactions.policy_snapshots (policy_id, version);

CREATE TABLE policy_transactions.policy_operations (
    operation_id uuid PRIMARY KEY,
    policy_id uuid NOT NULL,
    candidate_version bigint NOT NULL,
    operation_type text NOT NULL CHECK (operation_type = 'ISSUE'),
    status text NOT NULL CHECK (status IN ('PENDING_ACCOUNTING', 'FINALIZED', 'REQUIRES_REVIEW')),
    effective_date date NOT NULL,
    accepted_at timestamptz NOT NULL,
    adjustment numeric NOT NULL CHECK (scale(adjustment) = 2),
    calculation_evidence jsonb NOT NULL CHECK (jsonb_typeof(calculation_evidence) = 'object'),
    FOREIGN KEY (policy_id, candidate_version)
        REFERENCES policy_transactions.policy_snapshots (policy_id, version)
);

CREATE UNIQUE INDEX policy_operations_one_pending_per_policy
    ON policy_transactions.policy_operations (policy_id)
    WHERE status IN ('PENDING_ACCOUNTING', 'REQUIRES_REVIEW');

-- Claim the key before writing the operation. The referenced row must exist at commit.
CREATE TABLE policy_transactions.issuance_idempotency (
    request_key varchar(128) PRIMARY KEY,
    request_fingerprint char(64) NOT NULL,
    operation_id uuid NOT NULL UNIQUE
        REFERENCES policy_transactions.policy_operations DEFERRABLE INITIALLY DEFERRED
);

GRANT SELECT, INSERT ON policy_transactions.policies,
    policy_transactions.policy_snapshots, policy_transactions.policy_operations,
    policy_transactions.issuance_idempotency TO ipeca_policy_app;
