ALTER TABLE policy_transactions.issuance_idempotency RENAME TO policy_request_keys;

ALTER TABLE policy_transactions.policy_operations
    DROP CONSTRAINT policy_operations_operation_type_check,
    ADD COLUMN endorsement jsonb,
    ADD CHECK (operation_type IN ('ISSUE', 'CHANGE_SUM_INSURED', 'ADD_VEHICLE', 'REMOVE_VEHICLE', 'CANCEL')),
    ADD CHECK (
        CASE WHEN operation_type IN ('ISSUE', 'CANCEL') THEN endorsement IS NULL
             ELSE endorsement IS NOT NULL AND jsonb_typeof(endorsement) = 'object'
        END
    ),
    ADD UNIQUE (policy_id, candidate_version);
