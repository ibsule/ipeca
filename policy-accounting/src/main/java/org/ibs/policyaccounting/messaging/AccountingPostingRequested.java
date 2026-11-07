package org.ibs.policyaccounting.messaging;

import org.ibs.policyaccounting.domain.PostingRequest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** The versioned policy event used to request one premium posting. */
record AccountingPostingRequested(
        UUID eventId, String type, int schemaVersion, UUID operationId, UUID policyId,
        long policyVersion, LocalDate effectiveDate, String currency, String adjustment,
        UUID calculationReference, UUID correlationId
) {
    PostingRequest posting() {
        if (eventId == null || operationId == null || policyId == null || policyVersion < 1
                || effectiveDate == null || adjustment == null || !adjustment.matches("-?[0-9]+\\.[0-9]{2}")
                || !operationId.equals(calculationReference) || !operationId.equals(correlationId)
                || !"NGN".equals(currency) || schemaVersion != 1 || !"AccountingPostingRequested".equals(type)) {
            throw new IllegalArgumentException("Invalid AccountingPostingRequested event");
        }
        return PostingRequest.premium(operationId, policyId, effectiveDate, new BigDecimal(adjustment));
    }
}
