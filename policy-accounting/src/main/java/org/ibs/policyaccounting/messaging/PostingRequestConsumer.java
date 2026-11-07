package org.ibs.policyaccounting.messaging;

import org.ibs.policyaccounting.application.PolicyAccounting;
import org.ibs.policyaccounting.domain.PostingReceipt;
import org.ibs.policyaccounting.domain.PostingRequest;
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
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Posts each request once and saves its result in the same transaction.
 * RabbitMQ acknowledges the delivery after that transaction commits.
 */
@Component
@ConditionalOnProperty(name = "ipeca.messaging.enabled", havingValue = "true")
public class PostingRequestConsumer {

    private final Counter duplicates;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final PolicyAccounting accounting;

    public PostingRequestConsumer(JdbcClient jdbc, JsonMapper json, PolicyAccounting accounting, MeterRegistry meters) {
        this.duplicates = meters.counter("ipeca.messaging.duplicates", "direction", "request");
        this.jdbc = jdbc;
        this.json = json;
        this.accounting = accounting;
    }

    @RabbitListener(queues = AccountingMessaging.REQUEST_QUEUE, containerFactory = "accountingListenerFactory")
    @Transactional
    public void accept(Message message) {
        AccountingPostingRequested event;
        PostingRequest posting;
        try {
            event = json.readValue(new String(message.getBody(), StandardCharsets.UTF_8), AccountingPostingRequested.class);
            if (event == null) {
                throw new IllegalArgumentException("Missing posting request");
            }
            posting = event.posting();
        } catch (JacksonException | IllegalArgumentException e) {
            throw new AmqpRejectAndDontRequeueException("Invalid posting request", e);
        }

        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(CAST(:id AS text), 0))")
                .param("id", event.policyId()).query((rs, row) -> Boolean.TRUE).single();

        List<AccountingPostingRequested> existing = jdbc.sql("""
                SELECT payload::text FROM policy_accounting.posting_inbox
                WHERE event_id = :eventId OR operation_id = :operationId
                """)
                .param("eventId", event.eventId()).param("operationId", event.operationId())
                .query((rs, row) -> json.readValue(rs.getString(1), AccountingPostingRequested.class)).list();
        if (!existing.isEmpty()) {
            if (existing.size() != 1 || !event.equals(existing.getFirst())) {
                throw new AmqpRejectAndDontRequeueException("Posting request reuses an event or operation ID");
            }
            duplicates.increment();
            return;
        }

        long lastVersion = jdbc.sql("""
                SELECT coalesce(max(policy_version), 0) FROM policy_accounting.posting_inbox
                WHERE policy_id = :policyId AND posted
                """)
                .param("policyId", event.policyId()).query(Long.class).single();
        if (event.policyVersion() != lastVersion + 1) {
            throw new IllegalStateException("Unexpected Accounting sequence for operation " + event.operationId());
        }

        Optional<PostingReceipt> prior = accounting.receipt(event.operationId());
        if (prior.isPresent() && !prior.orElseThrow().request().equals(posting)) {
            saveOutcome(event, null, "Operation ID belongs to a different accounting posting");
            return;
        }

        saveOutcome(event, accounting.post(posting).postedAt(), null);
    }

    private void saveOutcome(AccountingPostingRequested event, Instant postedAt, String reason) {
        boolean posted = postedAt != null;
        jdbc.sql("""
                INSERT INTO policy_accounting.posting_inbox
                    (event_id, operation_id, policy_id, policy_version, posted, payload)
                VALUES (:eventId, :operationId, :policyId, :version, :posted, CAST(:payload AS jsonb))
                """)
                .param("eventId", event.eventId()).param("operationId", event.operationId())
                .param("policyId", event.policyId()).param("version", event.policyVersion())
                .param("posted", posted).param("payload", json.writeValueAsString(event)).update();

        AccountingPostingResult result = new AccountingPostingResult(
                UUID.randomUUID(), posted ? "AccountingPosted" : "AccountingPostingRejected", 1,
                event.eventId(), event.operationId(), event.policyId(), event.policyVersion(),
                event.effectiveDate(), event.currency(), event.adjustment(), event.correlationId(), postedAt, reason
        );
        jdbc.sql("""
                INSERT INTO policy_accounting.result_outbox (event_id, operation_id, payload)
                VALUES (:eventId, :operationId, CAST(:payload AS jsonb))
                """)
                .param("eventId", result.eventId()).param("operationId", event.operationId())
                .param("payload", json.writeValueAsString(result)).update();
    }
}
