package org.ibs.policytransactions.messaging;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Accounting's durable outcome for a specific request event and policy version. */
record AccountingPostingResult(
        UUID eventId, String type, int schemaVersion, UUID requestEventId,
        UUID operationId, UUID policyId, long policyVersion, LocalDate effectiveDate,
        String currency, String adjustment, UUID correlationId, Instant postedAt, String reason
) {
}
