package org.ibs.policytransactions.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.Map;

/**
 * Samples durable delivery backlog without querying PostgreSQL during a
 * metrics scrape. A failed sample reports unavailable measurements as NaN.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class DeliveryMetrics implements MeterBinder {

    private static final Logger log = LoggerFactory.getLogger(DeliveryMetrics.class);
    private final JdbcClient jdbc;
    private volatile Map<String, Double> sample = Map.of();

    public DeliveryMetrics(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        gauge(registry, "ipeca.outbox.pending", "pending", "Unpublished outbox events", null);
        gauge(registry, "ipeca.outbox.oldest.age", "oldest", "Age of the oldest unpublished event", "seconds");
        gauge(registry, "ipeca.outbox.retry.attempts", "retries", "Recorded publisher retries across retained events", null);
        gauge(registry, "ipeca.policy.operations.pending", "operations", "Policy operations awaiting Accounting", null);
        gauge(registry, "ipeca.policy.operations.oldest.age", "operationAge", "Age of the oldest pending operation", "seconds");
        gauge(registry, "ipeca.policy.operations.review", "review", "Policy operations requiring review", null);
        Gauge.builder("ipeca.delivery.sample.available", this, metrics -> metrics.sample.isEmpty() ? 0 : 1)
                .description("Whether the latest delivery metrics sample succeeded")
                .register(registry);
    }

    /** Refreshes the sample at startup and every ten seconds thereafter. */
    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(fixedDelay = 10_000, initialDelay = 10_000)
    public void refresh() {
        try {
            sample = jdbc.sql("""
                    SELECT count(*) FILTER (WHERE published_at IS NULL) AS pending,
                           coalesce(greatest(0, extract(epoch FROM now() -
                               min(created_at) FILTER (WHERE published_at IS NULL))), 0) AS oldest,
                           coalesce(sum(attempts), 0) AS retries,
                           (SELECT count(*) FROM policy_transactions.policy_operations
                            WHERE status = 'PENDING_ACCOUNTING') AS operations,
                           (SELECT coalesce(greatest(0, extract(epoch FROM now() - min(accepted_at))), 0)
                            FROM policy_transactions.policy_operations
                            WHERE status = 'PENDING_ACCOUNTING') AS operation_age,
                           (SELECT count(*) FROM policy_transactions.policy_operations
                            WHERE status = 'REQUIRES_REVIEW') AS review
                    FROM policy_transactions.accounting_outbox
                    """)
                    .query((rs, row) -> Map.of(
                            "pending", rs.getDouble("pending"),
                            "oldest", rs.getDouble("oldest"),
                            "retries", rs.getDouble("retries"),
                            "operations", rs.getDouble("operations"),
                            "operationAge", rs.getDouble("operation_age"),
                            "review", rs.getDouble("review")))
                    .single();
        } catch (DataAccessException e) {
            sample = Map.of();
            log.warn("Delivery metrics sample unavailable: {}", e.getClass().getSimpleName());
        }
    }

    private void gauge(MeterRegistry registry, String name, String key, String description, String unit) {
        Gauge.builder(name, this, metrics -> metrics.sample.getOrDefault(key, Double.NaN))
                .description(description).baseUnit(unit).register(registry);
    }
}
