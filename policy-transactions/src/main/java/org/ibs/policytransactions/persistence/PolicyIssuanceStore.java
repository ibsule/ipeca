package org.ibs.policytransactions.persistence;

import org.ibs.policytransactions.application.PolicyActor;
import org.ibs.policytransactions.application.PolicyOperation;
import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.policy.PolicySnapshot;
import org.ibs.policytransactions.domain.premium.PremiumCalculation;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

/**
 * Stores issuance candidates and receipts in PostgreSQL. The application
 * service supplies the transaction that joins the key claim and issuance writes.
 */
@Repository
public class PolicyIssuanceStore {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public PolicyIssuanceStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Claims the key, or leaves its existing owner in place on a replay. */
    public boolean claim(PolicyActor actor, String key, String fingerprint, UUID operationId) {
        return jdbc.sql("""
                INSERT INTO policy_transactions.issuance_idempotency
                    (actor_issuer, actor_subject, request_key, request_fingerprint, operation_id)
                VALUES (:issuer, :subject, :key, :fingerprint, :operationId)
                ON CONFLICT (actor_issuer, actor_subject, request_key) DO NOTHING
                """)
                .param("issuer", actor.issuer())
                .param("subject", actor.subject())
                .param("key", key)
                .param("fingerprint", fingerprint)
                .param("operationId", operationId)
                .update() == 1;
    }

    public KeyClaim existingClaim(PolicyActor actor, String key) {
        return jdbc.sql("""
                SELECT request_fingerprint, operation_id
                FROM policy_transactions.issuance_idempotency
                WHERE actor_issuer = :issuer AND actor_subject = :subject AND request_key = :key
                """)
                .param("issuer", actor.issuer())
                .param("subject", actor.subject())
                .param("key", key)
                .query((rs, row) -> new KeyClaim(
                        rs.getString("request_fingerprint"),
                        rs.getObject("operation_id", UUID.class)))
                .single();
    }

    public void insert(
            PolicyActor actor, PolicyOperation operation, PolicySnapshot snapshot, PremiumCalculation evidence
    ) {
        jdbc.sql("""
                INSERT INTO policy_transactions.policies (policy_id)
                VALUES (:policyId)
                """)
                .param("policyId", operation.policyId())
                .update();

        jdbc.sql("""
                INSERT INTO policy_transactions.policy_snapshots (policy_id, version, snapshot)
                VALUES (:policyId, :version, CAST(:snapshot AS jsonb))
                """)
                .param("policyId", operation.policyId())
                .param("version", snapshot.version())
                .param("snapshot", json.writeValueAsString(snapshot))
                .update();

        jdbc.sql("""
                INSERT INTO policy_transactions.policy_operations (
                    operation_id, policy_id, candidate_version, operation_type, status,
                    effective_date, accepted_at, adjustment, calculation_evidence, actor_issuer, actor_subject
                )
                VALUES (
                    :operationId, :policyId, :version, 'ISSUE', :status,
                    :effectiveDate, :acceptedAt, :adjustment, CAST(:evidence AS jsonb), :issuer, :subject
                )
                """)
                .param("operationId", operation.operationId())
                .param("policyId", operation.policyId())
                .param("version", operation.candidateVersion())
                .param("status", operation.status())
                .param("effectiveDate", operation.effectiveDate())
                .param("acceptedAt", operation.acceptedAt().atOffset(ZoneOffset.UTC))
                .param("adjustment", operation.adjustment().amount())
                .param("evidence", json.writeValueAsString(evidence))
                .param("issuer", actor.issuer())
                .param("subject", actor.subject())
                .update();
    }

    public Optional<PolicyOperation> findOperation(PolicyActor actor, UUID operationId) {
        return jdbc.sql("""
                SELECT operation_id, policy_id, candidate_version, status,
                       effective_date, accepted_at, adjustment
                FROM policy_transactions.policy_operations
                WHERE operation_id = :operationId
                  AND actor_issuer = :issuer AND actor_subject = :subject
                """)
                .param("issuer", actor.issuer())
                .param("subject", actor.subject())
                .param("operationId", operationId)
                .query((rs, row) -> new PolicyOperation(
                        rs.getObject("operation_id", UUID.class),
                        rs.getObject("policy_id", UUID.class),
                        rs.getLong("candidate_version"),
                        rs.getString("status"),
                        rs.getObject("effective_date", LocalDate.class),
                        rs.getObject("accepted_at", OffsetDateTime.class).toInstant(),
                        new Money(rs.getBigDecimal("adjustment"))))
                .optional();
    }

    /** Associates a client request fingerprint with its accepted operation. */
    public record KeyClaim(String fingerprint, UUID operationId) {
    }
}
