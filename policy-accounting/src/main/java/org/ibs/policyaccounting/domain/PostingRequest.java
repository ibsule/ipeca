package org.ibs.policyaccounting.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * A signed NGN adjustment identified by the originating operation. Positive
 * amounts are charges and negative amounts are credits. A correction carries
 * the original operation and the identity that authorized the adjustment.
 */
public record PostingRequest(
        UUID operationId,
        UUID policyId,
        LocalDate effectiveDate,
        BigDecimal adjustment,
        Correction correction
) {
    public PostingRequest {
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(policyId, "policyId");
        Objects.requireNonNull(effectiveDate, "effectiveDate");
        Objects.requireNonNull(adjustment, "adjustment");
        adjustment = adjustment.setScale(2, RoundingMode.UNNECESSARY);

        if (correction != null
                && (operationId.equals(correction.originalOperationId()) || adjustment.signum() == 0)) {
            throw new IllegalArgumentException("A correction requires a distinct operation and a nonzero adjustment");
        }
    }

    /** Creates a premium posting without a manual correction reference. */
    public static PostingRequest premium(
            UUID operationId, UUID policyId, LocalDate effectiveDate, BigDecimal adjustment
    ) {
        return new PostingRequest(operationId, policyId, effectiveDate, adjustment, null);
    }

    /** Records the original posting, reason, and authenticated actor for a correction. */
    public record Correction(UUID originalOperationId, String reason, String issuer, String subject) {
        public Correction {
            Objects.requireNonNull(originalOperationId, "originalOperationId");
            if (reason == null || reason.isBlank() || issuer == null || issuer.isBlank()
                    || subject == null || subject.isBlank()) {
                throw new IllegalArgumentException("A correction requires a reason and an authenticated actor");
            }
            reason = reason.strip();
        }
    }
}
