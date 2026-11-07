package org.ibs.policytransactions.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Reports operations that need reconciliation after five minutes. An
 * unpublished request points to the relay. A published request calls
 * for checking Accounting's receipt, result outbox, and dead-letter queue.
 */
@Component
@ConditionalOnProperty(name = "ipeca.messaging.enabled", havingValue = "true")
class PendingAccountingReport {

    private static final Logger log = LoggerFactory.getLogger(PendingAccountingReport.class);
    private final JdbcClient jdbc;

    PendingAccountingReport(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(fixedDelay = 60_000)
    void report() {
        jdbc.sql("""
                SELECT o.operation_id, o.policy_id, o.status,
                       CASE WHEN x.event_id IS NULL THEN 'NO_REQUEST'
                            WHEN x.published_at IS NULL THEN 'REQUEST_UNPUBLISHED'
                            ELSE 'AWAITING_ACCOUNTING_RESULT' END AS stage
                FROM policy_transactions.policy_operations o
                LEFT JOIN policy_transactions.accounting_outbox x USING (operation_id)
                WHERE o.status IN ('PENDING_ACCOUNTING', 'REQUIRES_REVIEW')
                  AND o.accepted_at < now() - interval '5 minutes'
                ORDER BY o.accepted_at
                LIMIT 20
                """)
                .query((rs, row) -> new StalledOperation(rs.getObject(1, UUID.class),
                        rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4)))
                .list()
                .forEach(operation -> log.warn("Accounting reconciliation: operation={} policy={} status={} stage={}",
                        operation.id(), operation.policyId(), operation.status(), operation.stage()));
    }

    /** An accepted policy operation that has yet to complete. */
    private record StalledOperation(UUID id, UUID policyId, String status, String stage) {
    }
}
