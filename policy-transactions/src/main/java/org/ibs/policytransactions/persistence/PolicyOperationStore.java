package org.ibs.policytransactions.persistence;

import org.ibs.policytransactions.application.PolicyActor;
import org.ibs.policytransactions.application.PolicyOperation;
import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.policy.PolicySnapshot;
import org.ibs.policytransactions.domain.policy.PolicyEndorsement;
import org.ibs.policytransactions.domain.premium.PremiumCalculation;
import org.ibs.policytransactions.messaging.AccountingPostingRequested;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Stores policy candidates, history, and operation receipts in PostgreSQL. The application
 * service supplies the transaction that joins the key claim, candidate writes,
 * and Accounting outbox entry.
 */
@Repository
public class PolicyOperationStore {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public PolicyOperationStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Claims the key, or leaves its existing owner in place on a replay. */
    public boolean claim(PolicyActor actor, String key, String fingerprint, UUID operationId) {
        return jdbc.sql("""
                INSERT INTO policy_transactions.policy_request_keys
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
                FROM policy_transactions.policy_request_keys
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

    public void insertPolicy(UUID policyId) {
        jdbc.sql("INSERT INTO policy_transactions.policies (policy_id) VALUES (:policyId)")
                .param("policyId", policyId)
                .update();
    }

    public void insertCandidate(
            PolicyActor actor, PolicyOperation operation, PolicySnapshot snapshot,
            PremiumCalculation evidence, String operationType, PolicyEndorsement endorsement
    ) {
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
                    effective_date, accepted_at, adjustment, calculation_evidence, actor_issuer, actor_subject, endorsement
                )
                VALUES (
                    :operationId, :policyId, :version, :operationType, :status,
                    :effectiveDate, :acceptedAt, :adjustment, CAST(:evidence AS jsonb), :issuer, :subject, CAST(:endorsement AS jsonb)
                )
                """)
                .param("operationId", operation.operationId())
                .param("policyId", operation.policyId())
                .param("version", operation.candidateVersion())
                .param("status", operation.status())
                .param("effectiveDate", operation.effectiveDate())
                .param("acceptedAt", operation.acceptedAt().atOffset(ZoneOffset.UTC))
                .param("adjustment", operation.adjustment().amount())
                .param("operationType", operationType)
                .param("endorsement", endorsement == null ? null : json.writeValueAsString(endorsement))
                .param("evidence", json.writeValueAsString(evidence))
                .param("issuer", actor.issuer())
                .param("subject", actor.subject())
                .update();
        enqueueAccountingRequest(operation);
    }

    private void enqueueAccountingRequest(PolicyOperation operation) {
        AccountingPostingRequested event = AccountingPostingRequested.from(operation);
        jdbc.sql("""
                INSERT INTO policy_transactions.accounting_outbox (event_id, operation_id, payload, created_at)
                VALUES (:eventId, :operationId, CAST(:payload AS jsonb), :createdAt)
                """)
                .param("eventId", event.eventId())
                .param("operationId", operation.operationId())
                .param("payload", json.writeValueAsString(event))
                .param("createdAt", operation.acceptedAt().atOffset(ZoneOffset.UTC))
                .update();
    }

    /** Lists the latest operation per policy issued by the caller, including pending issuance. */
    public List<PolicyOperation> listPolicies(PolicyActor actor, int limit, int offset) {
        return jdbc.sql("""
                SELECT latest.operation_id, latest.policy_id, latest.candidate_version, latest.status,
                       latest.effective_date, latest.accepted_at, latest.adjustment
                FROM policy_transactions.policy_operations issuance
                JOIN LATERAL (
                    SELECT o.* FROM policy_transactions.policy_operations o
                    WHERE o.policy_id = issuance.policy_id
                    ORDER BY o.candidate_version DESC LIMIT 1
                ) latest ON true
                WHERE issuance.operation_type = 'ISSUE'
                  AND issuance.actor_issuer = :issuer AND issuance.actor_subject = :subject
                ORDER BY issuance.accepted_at DESC, issuance.policy_id
                LIMIT :limit OFFSET :offset
                """)
                .param("issuer", actor.issuer()).param("subject", actor.subject())
                .param("limit", limit).param("offset", offset)
                .query((rs, row) -> new PolicyOperation(
                        rs.getObject("operation_id", UUID.class), rs.getObject("policy_id", UUID.class),
                        rs.getLong("candidate_version"), rs.getString("status"),
                        rs.getObject("effective_date", LocalDate.class),
                        rs.getObject("accepted_at", OffsetDateTime.class).toInstant(),
                        new Money(rs.getBigDecimal("adjustment"))))
                .list();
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

    /**
     * Serializes commands for one policy until commit without granting the
     * application permission to update authoritative versions.
     */
    public void lockPolicy(UUID policyId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(CAST(:policyId AS text), 0))")
                .param("policyId", policyId)
                .query((rs, row) -> Boolean.TRUE)
                .single();
    }

    public Optional<OwnedPolicy> findOwnedPolicy(PolicyActor actor, UUID policyId) {
        return jdbc.sql("""
                SELECT p.authoritative_version,
                       EXISTS (SELECT 1 FROM policy_transactions.policy_operations pending
                               WHERE pending.policy_id = p.policy_id
                                 AND pending.status IN ('PENDING_ACCOUNTING', 'REQUIRES_REVIEW')) AS pending
                FROM policy_transactions.policies p
                JOIN policy_transactions.policy_operations issuance
                  ON issuance.policy_id = p.policy_id AND issuance.operation_type = 'ISSUE'
                WHERE p.policy_id = :policyId
                  AND issuance.actor_issuer = :issuer AND issuance.actor_subject = :subject
                """)
                .param("policyId", policyId)
                .param("issuer", actor.issuer())
                .param("subject", actor.subject())
                .query((rs, row) -> new OwnedPolicy(
                        rs.getObject("authoritative_version", Long.class), rs.getBoolean("pending")))
                .optional();
    }

    public List<StoredVersion> finalizedVersions(UUID policyId, long authoritativeVersion) {
        return jdbc.sql("""
                SELECT s.snapshot, o.operation_type, o.effective_date, o.endorsement
                FROM policy_transactions.policy_operations o
                JOIN policy_transactions.policy_snapshots s
                  ON s.policy_id = o.policy_id AND s.version = o.candidate_version
                WHERE o.policy_id = :policyId AND o.status = 'FINALIZED'
                  AND s.version <= :version
                ORDER BY s.version
                """)
                .param("policyId", policyId)
                .param("version", authoritativeVersion)
                .query((rs, row) -> new StoredVersion(
                        json.readValue(rs.getString("snapshot"), PolicySnapshot.class),
                        rs.getString("operation_type"),
                        rs.getObject("effective_date", LocalDate.class),
                        rs.getString("endorsement")))
                .list();
    }

    public <T extends PolicyEndorsement> T readEndorsement(StoredVersion version, Class<T> type) {
        return json.readValue(version.endorsementJson(), type);
    }

    /** The current version and pending-operation flag for a policy owned by the caller. */
    public record OwnedPolicy(Long authoritativeVersion, boolean pending) {
    }

    /** A finalized snapshot and the effective change that produced it. */
    public record StoredVersion(
            PolicySnapshot snapshot, String operationType, LocalDate effectiveDate, String endorsementJson
    ) {
    }

    /** Associates a client request fingerprint with its accepted operation. */
    public record KeyClaim(String fingerprint, UUID operationId) {
    }
}
