package org.ibs.policytransactions.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Publishes one due outbox event at a time. An event remains eligible for
 * retry until RabbitMQ confirms that it was routed.
 */
@Component
@ConditionalOnProperty(name = "ipeca.messaging.enabled", havingValue = "true")
public class AccountingOutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(AccountingOutboxRelay.class);

    private final JdbcClient jdbc;
    private final RabbitTemplate rabbit;

    public AccountingOutboxRelay(JdbcClient jdbc, RabbitTemplate rabbit) {
        this.jdbc = jdbc;
        this.rabbit = rabbit;
    }

    @Scheduled(fixedDelayString = "${ipeca.messaging.poll-delay-ms:500}")
    @Transactional
    public void publishNext() {
        jdbc.sql("""
                SELECT event_id, payload::text
                FROM policy_transactions.accounting_outbox
                WHERE published_at IS NULL AND next_attempt_at <= now()
                ORDER BY next_attempt_at, created_at, event_id
                LIMIT 1 FOR UPDATE SKIP LOCKED
                """)
                .query((rs, row) -> new PendingEvent(rs.getObject(1, UUID.class), rs.getString(2)))
                .optional()
                .ifPresent(this::publish);
    }

    private void publish(PendingEvent event) {
        CorrelationData correlation = new CorrelationData(event.id().toString());
        try {
            rabbit.send(AccountingMessaging.EXCHANGE, AccountingMessaging.REQUEST_ROUTE,
                    MessageBuilder.withBody(event.payload().getBytes(StandardCharsets.UTF_8))
                            .setContentType("application/json")
                            .setMessageId(event.id().toString())
                            .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                            .build(), correlation);
            if (!correlation.getFuture().get(5, TimeUnit.SECONDS).isAck()
                    || correlation.getReturned() != null) {
                retry(event, "Broker did not confirm a route");
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (AmqpException | ExecutionException | TimeoutException e) {
            retry(event, e.getClass().getSimpleName());
            return;
        }

        jdbc.sql("UPDATE policy_transactions.accounting_outbox SET published_at = now() WHERE event_id = :id")
                .param("id", event.id()).update();
    }

    private void retry(PendingEvent event, String reason) {
        jdbc.sql("""
                UPDATE policy_transactions.accounting_outbox
                SET attempts = attempts + 1,
                    next_attempt_at = now() + make_interval(secs => (1 << least(attempts, 6)))
                WHERE event_id = :id
                """).param("id", event.id()).update();
        log.warn("Accounting outbox event {} will retry: {}", event.id(), reason);
    }

    /** The serialized event held by the current relay transaction. */
    private record PendingEvent(UUID id, String payload) {
    }
}
