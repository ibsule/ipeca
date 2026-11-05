-- Empty actor values preserve pre-authentication rows without assigning an owner.
ALTER TABLE policy_transactions.policy_operations
    ADD COLUMN actor_issuer text NOT NULL DEFAULT '',
    ADD COLUMN actor_subject text NOT NULL DEFAULT '',
    ADD UNIQUE (operation_id, actor_issuer, actor_subject);

ALTER TABLE policy_transactions.issuance_idempotency
    ADD COLUMN actor_issuer text NOT NULL DEFAULT '',
    ADD COLUMN actor_subject text NOT NULL DEFAULT '';

ALTER TABLE policy_transactions.issuance_idempotency
    DROP CONSTRAINT issuance_idempotency_pkey,
    ADD PRIMARY KEY (actor_issuer, actor_subject, request_key),
    DROP CONSTRAINT issuance_idempotency_operation_id_fkey,
    ADD FOREIGN KEY (operation_id, actor_issuer, actor_subject)
        REFERENCES policy_transactions.policy_operations
            (operation_id, actor_issuer, actor_subject)
        DEFERRABLE INITIALLY DEFERRED,
    ALTER COLUMN actor_issuer DROP DEFAULT,
    ALTER COLUMN actor_subject DROP DEFAULT;

ALTER TABLE policy_transactions.policy_operations
    ALTER COLUMN actor_issuer DROP DEFAULT,
    ALTER COLUMN actor_subject DROP DEFAULT;
