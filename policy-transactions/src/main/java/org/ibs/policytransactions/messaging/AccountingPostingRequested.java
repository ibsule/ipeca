package org.ibs.policytransactions.messaging;

import org.ibs.policytransactions.application.PolicyOperation;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The versioned request sent to Accounting for an accepted policy change.
 * The operation ID identifies the financial effect and references its saved
 * calculation. The event ID identifies this message across delivery attempts.
 */
public record AccountingPostingRequested(
        UUID eventId,
        String type,
        int schemaVersion,
        UUID operationId,
        UUID policyId,
        long policyVersion,
        LocalDate effectiveDate,
        String currency,
        String adjustment,
        UUID calculationReference,
        UUID correlationId
) {
    public static AccountingPostingRequested from(PolicyOperation operation) {
        return new AccountingPostingRequested(
                UUID.randomUUID(), "AccountingPostingRequested", 1,
                operation.operationId(), operation.policyId(), operation.candidateVersion(),
                operation.effectiveDate(), "NGN", operation.adjustment().amount().toPlainString(),
                operation.operationId(), operation.operationId()
        );
    }
}
