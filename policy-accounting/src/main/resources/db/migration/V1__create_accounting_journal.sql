CREATE TABLE policy_accounting.posting_receipts (
    operation_id uuid PRIMARY KEY,
    policy_id uuid NOT NULL,
    effective_date date NOT NULL,
    posted_at timestamptz NOT NULL,
    currency text NOT NULL DEFAULT 'NGN' CHECK (currency = 'NGN'),
    adjustment numeric NOT NULL CHECK (scale(adjustment) IS NOT DISTINCT FROM 2),
    corrects_operation_id uuid,
    correction_reason text,
    actor_issuer text,
    actor_subject text,
    UNIQUE (policy_id, operation_id),
    FOREIGN KEY (policy_id, corrects_operation_id)
        REFERENCES policy_accounting.posting_receipts (policy_id, operation_id),
    CHECK (
        (corrects_operation_id IS NULL AND correction_reason IS NULL
            AND actor_issuer IS NULL AND actor_subject IS NULL)
        OR
        (corrects_operation_id IS NOT NULL AND corrects_operation_id <> operation_id
            AND adjustment <> 0
            AND correction_reason IS NOT NULL AND btrim(correction_reason) <> ''
            AND actor_issuer IS NOT NULL AND btrim(actor_issuer) <> ''
            AND actor_subject IS NOT NULL AND btrim(actor_subject) <> '')
    )
);

CREATE INDEX posting_receipts_policy_statement
    ON policy_accounting.posting_receipts (policy_id, effective_date, posted_at, operation_id);

CREATE TABLE policy_accounting.journal_lines (
    operation_id uuid NOT NULL REFERENCES policy_accounting.posting_receipts,
    account text NOT NULL CHECK (account IN ('POLICY_RECEIVABLE', 'PREMIUM_CONTROL')),
    side text NOT NULL CHECK (side IN ('DEBIT', 'CREDIT')),
    amount numeric NOT NULL CHECK (amount > 0 AND scale(amount) IS NOT DISTINCT FROM 2),
    PRIMARY KEY (operation_id, account)
);

-- Both the receipt and its lines are visible when the transaction commits.
CREATE FUNCTION policy_accounting.check_journal_balance()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
    signed_amount numeric;
    line_count bigint;
    matching_lines bigint;
    expected_lines integer;
BEGIN
    SELECT adjustment INTO STRICT signed_amount
        FROM policy_accounting.posting_receipts WHERE operation_id = NEW.operation_id;

    SELECT count(*), count(*) FILTER (
        WHERE amount = abs(signed_amount)
          AND side = CASE
              WHEN (account = 'POLICY_RECEIVABLE') = (signed_amount > 0) THEN 'DEBIT'
              ELSE 'CREDIT'
          END
    ) INTO line_count, matching_lines
    FROM policy_accounting.journal_lines WHERE operation_id = NEW.operation_id;

    expected_lines := CASE WHEN signed_amount = 0 THEN 0 ELSE 2 END;
    IF line_count <> expected_lines OR matching_lines <> expected_lines THEN
        RAISE EXCEPTION 'Journal lines do not match receipt %', NEW.operation_id
            USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER receipt_requires_balanced_journal
    AFTER INSERT ON policy_accounting.posting_receipts
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW
    EXECUTE FUNCTION policy_accounting.check_journal_balance();

CREATE CONSTRAINT TRIGGER journal_line_matches_receipt
    AFTER INSERT ON policy_accounting.journal_lines
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW
    EXECUTE FUNCTION policy_accounting.check_journal_balance();

GRANT SELECT, INSERT ON policy_accounting.posting_receipts,
    policy_accounting.journal_lines TO ipeca_accounting_app;
