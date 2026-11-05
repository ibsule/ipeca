package org.ibs.policytransactions.application;

import org.ibs.policytransactions.domain.money.Money;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The durable receipt for an accepted policy operation. A pending receipt
 * identifies the proposed version while Accounting confirmation is outstanding.
 */
public record PolicyOperation(
        UUID operationId,
        UUID policyId,
        long candidateVersion,
        String status,
        LocalDate effectiveDate,
        Instant acceptedAt,
        Money adjustment
) {
}
