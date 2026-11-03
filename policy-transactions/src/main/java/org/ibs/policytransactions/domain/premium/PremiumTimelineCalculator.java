package org.ibs.policytransactions.domain.premium;

import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.policy.PolicySnapshot;
import org.ibs.policytransactions.domain.policy.SumInsuredEndorsement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Projects the premium through the policy's original expiry. An endorsement
 * starts a new coverage segment on its effective date. Each segment is priced
 * using the snapshot in effect for those days and the day count of the
 * original term.
 *
 * <p>The timeline begins at policy version one. Endorsement dates must be
 * strictly increasing, and each change must build on the snapshot produced
 * by the preceding change or by issuance.
 *
 * <p>Segment amounts retain their full precision until the total is rounded
 * to the nearest kobo using {@code HALF_UP}.
 */
public final class PremiumTimelineCalculator {

    public Money projectedPremium(
            PolicySnapshot issued,
            List<SumInsuredEndorsement> endorsements
    ) {
        Objects.requireNonNull(issued, "issued must not be null");

        if (issued.version() != 1) {
            throw new IllegalArgumentException(
                    "timeline must begin with policy version 1"
            );
        }

        PolicySnapshot current = issued;
        LocalDate segmentStart = issued.period().startInclusive();
        BigDecimal weightedPremium = BigDecimal.ZERO;

        for (SumInsuredEndorsement endorsement : List.copyOf(endorsements)) {
            if (!endorsement.before().equals(current)) {
                throw new IllegalArgumentException(
                        "endorsement must start from the current snapshot"
                );
            }

            LocalDate changeDate = endorsement.effectiveDate();

            if (!changeDate.isAfter(segmentStart)) {
                throw new IllegalArgumentException(
                        "endorsement dates must be strictly increasing"
                );
            }

            weightedPremium = weightedPremium.add(
                    weightedSegment(current, segmentStart, changeDate)
            );

            current = endorsement.proposedSnapshot();
            segmentStart = changeDate;
        }

        weightedPremium = weightedPremium.add(
                weightedSegment(
                        current,
                        segmentStart,
                        issued.period().endExclusive()
                )
        );

        return new Money(weightedPremium.divide(
                BigDecimal.valueOf(issued.period().totalDays()),
                2,
                RoundingMode.HALF_UP
        ));
    }

    /**
     * Quotes the premium change for a proposed endorsement. The adjustment is
     * the difference between the rounded projection with the proposal and
     * the rounded projection based on finalized history.
     *
     * @param issued the original policy snapshot at version one
     * @param finalizedEndorsements the finalized changes in effective-date order
     * @param proposed the next change to price against that history
     * @return the signed adjustment, positive for a charge, negative for a
     *         credit, or zero when the rounded projections match
     * @throws IllegalArgumentException if the timeline starts at a version other
     *         than one, the snapshots fail to form a continuous history, or the
     *         effective dates fail to increase strictly
     */
    public Money endorsementAdjustment(
            PolicySnapshot issued,
            List<SumInsuredEndorsement> finalizedEndorsements,
            SumInsuredEndorsement proposed
    ) {
        List<SumInsuredEndorsement> proposedHistory =
                new ArrayList<>(finalizedEndorsements);

        Money previousTarget = projectedPremium(issued, proposedHistory);
        proposedHistory.add(proposed);
        Money proposedTarget = projectedPremium(issued, proposedHistory);

        return proposedTarget.subtract(previousTarget);
    }

    private BigDecimal weightedSegment(
            PolicySnapshot snapshot,
            LocalDate startInclusive,
            LocalDate endExclusive
    ) {
        long days = ChronoUnit.DAYS.between(startInclusive, endExclusive);

        return snapshot.ratingRule()
                .exactFullTermPremium(snapshot.vehicles())
                .multiply(BigDecimal.valueOf(days));
    }
}