package org.ibs.policytransactions.messaging;

import org.ibs.policytransactions.persistence.PolicyOperationStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Applies Accounting's result to the matching pending policy change.
 * Successful posting advances the authoritative version. Rejection leaves
 * the current version in place and marks the operation for review.
 */
@Component
@ConditionalOnProperty(name = "ipeca.messaging.enabled", havingValue = "true")
public class PostingResultConsumer {

    private final Counter duplicates;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final PolicyOperationStore policies;

    public PostingResultConsumer(JdbcClient jdbc, JsonMapper json, PolicyOperationStore policies, MeterRegistry meters) {
        this.duplicates = meters.counter("ipeca.messaging.duplicates", "direction", "result");
        this.jdbc = jdbc;
        this.json = json;
        this.policies = policies;
    }

    @RabbitListener(queues = AccountingMessaging.RESULT_QUEUE, containerFactory = "accountingListenerFactory")
    @Transactional
    public void accept(Message message) {
        AccountingPostingResult result;
        try {
            result = json.readValue(new String(message.getBody(), StandardCharsets.UTF_8), AccountingPostingResult.class);
        } catch (JacksonException e) {
            throw new AmqpRejectAndDontRequeueException("Invalid Accounting result", e);
        }
        if (!valid(result)) {
            throw new AmqpRejectAndDontRequeueException("Invalid Accounting result");
        }

        policies.lockPolicy(result.policyId());
        List<AccountingPostingResult> existing = jdbc.sql("""
                SELECT payload::text FROM policy_transactions.accounting_result_inbox
                WHERE event_id = :eventId OR operation_id = :operationId
                """)
                .param("eventId", result.eventId()).param("operationId", result.operationId())
                .query((rs, row) -> json.readValue(rs.getString(1), AccountingPostingResult.class)).list();
        if (!existing.isEmpty()) {
            if (existing.size() != 1 || !result.equals(existing.getFirst())) {
                throw new AmqpRejectAndDontRequeueException("Accounting result reuses an event or operation ID");
            }
            duplicates.increment();
            return;
        }

        PendingChange change = jdbc.sql("""
                SELECT o.status, coalesce(p.authoritative_version, 0) AS current_version, x.payload::text
                FROM policy_transactions.policy_operations o
                JOIN policy_transactions.policies p USING (policy_id)
                JOIN policy_transactions.accounting_outbox x USING (operation_id)
                WHERE o.operation_id = :operationId AND o.policy_id = :policyId
                """)
                .param("operationId", result.operationId()).param("policyId", result.policyId())
                .query((rs, row) -> new PendingChange(rs.getString("status"), rs.getLong("current_version"),
                        json.readValue(rs.getString(3), AccountingPostingRequested.class)))
                .optional().orElseThrow(() -> new AmqpRejectAndDontRequeueException("Unknown policy operation"));

        if (!"PENDING_ACCOUNTING".equals(change.status()) || !matches(result, change.request())
                || result.policyVersion() != change.currentVersion() + 1) {
            throw new AmqpRejectAndDontRequeueException("Accounting result does not match the pending version");
        }

        jdbc.sql("""
                INSERT INTO policy_transactions.accounting_result_inbox (event_id, operation_id, payload)
                VALUES (:eventId, :operationId, CAST(:payload AS jsonb))
                """)
                .param("eventId", result.eventId()).param("operationId", result.operationId())
                .param("payload", json.writeValueAsString(result)).update();
        jdbc.sql("UPDATE policy_transactions.policy_operations SET status = :status WHERE operation_id = :id")
                .param("status", result.postedAt() == null ? "REQUIRES_REVIEW" : "FINALIZED")
                .param("id", result.operationId()).update();

        if (result.postedAt() != null) {
            jdbc.sql("UPDATE policy_transactions.policies SET authoritative_version = :version WHERE policy_id = :id")
                    .param("version", result.policyVersion()).param("id", result.policyId()).update();
        }
    }

    private static boolean valid(AccountingPostingResult result) {
        if (result == null || result.schemaVersion() != 1 || result.eventId() == null
                || result.requestEventId() == null || result.operationId() == null || result.policyId() == null) {
            return false;
        }
        return ("AccountingPosted".equals(result.type()) && result.postedAt() != null && result.reason() == null)
                || ("AccountingPostingRejected".equals(result.type()) && result.postedAt() == null
                    && result.reason() != null && !result.reason().isBlank());
    }

    private static boolean matches(AccountingPostingResult result, AccountingPostingRequested request) {
        return result.requestEventId().equals(request.eventId())
                && result.policyVersion() == request.policyVersion()
                && Objects.equals(result.effectiveDate(), request.effectiveDate())
                && Objects.equals(result.currency(), request.currency())
                && Objects.equals(result.adjustment(), request.adjustment())
                && Objects.equals(result.correlationId(), request.correlationId());
    }

    /** The candidate and its expected message under the policy lock. */
    private record PendingChange(String status, long currentVersion, AccountingPostingRequested request) {
    }
}
