-- Demo time belongs to an identity. Policy acceptance times retain their real timestamps.
CREATE TABLE policy_transactions.demo_business_dates (
    actor_issuer text NOT NULL,
    actor_subject text NOT NULL,
    business_date date NOT NULL CHECK (business_date BETWEEN DATE '0001-01-01' AND DATE '9998-12-31'),
    PRIMARY KEY (actor_issuer, actor_subject)
);

GRANT SELECT, INSERT, UPDATE ON policy_transactions.demo_business_dates TO ipeca_policy_app;
