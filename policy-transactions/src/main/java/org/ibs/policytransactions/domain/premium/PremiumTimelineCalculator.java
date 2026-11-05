package org.ibs.policytransactions.domain.premium;

import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.policy.CoveragePeriod;
import org.ibs.policytransactions.domain.policy.PolicyEndorsement;
import org.ibs.policytransactions.domain.policy.PolicySnapshot;
import org.ibs.policytransactions.domain.policy.PolicyTimeline;
import org.ibs.policytransactions.domain.premium.PremiumCalculation.Projection;
import org.ibs.policytransactions.domain.premium.PremiumCalculation.Segment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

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

    private static final String CALCULATION_VERSION = "timeline-v1";
    private static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    /**
     * Projects the premium through the original expiry, including all supplied
     * endorsements. Exact segment amounts are combined before the total rounds
     * to the nearest kobo using {@code HALF_UP}.
     *
     * @param issued the original policy snapshot at version one
     * @param endorsements the changes in strictly increasing effective-date order
     * @return the rounded premium for the complete coverage timeline
     */
    public Money projectedPremium(
            PolicySnapshot issued,
            List<? extends PolicyEndorsement> endorsements
    ) {
        Objects.requireNonNull(issued, "issued must not be null");

        return premiumThrough(
                issued,
                endorsements,
                issued.period().endExclusive()
        ).premium();
    }

    private Projection premiumThrough(
            PolicySnapshot issued,
            List<? extends PolicyEndorsement> endorsements,
            LocalDate cutoff
    ) {
        Objects.requireNonNull(issued, "issued must not be null");
        Objects.requireNonNull(cutoff, "cutoff must not be null");

        if (issued.version() != 1) {
            throw new IllegalArgumentException(
                    "timeline must begin with policy version 1"
            );
        }

        PolicySnapshot current = issued;
        LocalDate segmentStart = issued.period().startInclusive();
        List<Segment> segments = new ArrayList<>();

        for (PolicyEndorsement endorsement : List.copyOf(endorsements)) {
            endorsement.validateAgainst(current, segmentStart);
            LocalDate changeDate = endorsement.effectiveDate();
            segments.add(segment(current, segmentStart, changeDate));

            current = endorsement.proposedSnapshot();
            segmentStart = changeDate;
        }

        if (!cutoff.isAfter(segmentStart)
                || cutoff.isAfter(issued.period().endExclusive())) {
            throw new IllegalArgumentException(
                    "cutoff must be after the latest change "
                            + "and on or before policy expiry"
            );
        }

        segments.add(segment(current, segmentStart, cutoff));

        BigDecimal weightedPremium = BigDecimal.ZERO;
        for (Segment segment : segments) {
            weightedPremium = weightedPremium.add(segment.exactFullTermPremium()
                    .multiply(BigDecimal.valueOf(segment.days())));
        }

        long originalTermDays = issued.period().totalDays();
        Money premium = new Money(weightedPremium.divide(
                BigDecimal.valueOf(originalTermDays), 2, ROUNDING
        ));
        return new Projection(originalTermDays, ROUNDING, segments, premium);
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
            List<? extends PolicyEndorsement> finalizedEndorsements,
            PolicyEndorsement proposed
    ) {
        List<PolicyEndorsement> proposedHistory =
                new ArrayList<>(finalizedEndorsements);

        Money previousTarget = projectedPremium(issued, proposedHistory);
        proposedHistory.add(proposed);
        Money proposedTarget = projectedPremium(issued, proposedHistory);

        return proposedTarget.subtract(previousTarget);
    }

    private Segment segment(
            PolicySnapshot snapshot,
            LocalDate startInclusive,
            LocalDate endExclusive
    ) {
        return new Segment(
                snapshot,
                new CoveragePeriod(startInclusive, endExclusive),
                snapshot.ratingRule().exactFullTermPremium(snapshot.vehicles())
        );
    }

    /**
     * Calculates premium earned before the cancellation date. The final coverage
     * segment ends at the start of that date, excluding cancellation day.
     *
     * @param issued the original policy snapshot at version one
     * @param finalizedEndorsements the finalized changes in effective-date order
     * @param cancellationDate the date after the latest change and before expiry
     * @return the rounded premium earned through the last covered day
     * @throws IllegalArgumentException if the history is invalid or cancellation
     *         falls outside the permitted dates
     */
    public Money earnedPremiumAtCancellation(
            PolicySnapshot issued,
            List<? extends PolicyEndorsement> finalizedEndorsements,
            LocalDate cancellationDate
    ) {
        Objects.requireNonNull(issued, "issued must not be null");
        Objects.requireNonNull(
                cancellationDate,
                "cancellationDate must not be null"
        );

        if (!cancellationDate.isBefore(issued.period().endExclusive())) {
            throw new IllegalArgumentException(
                    "cancellationDate must be before policy expiry"
            );
        }

        return premiumThrough(
                issued,
                finalizedEndorsements,
                cancellationDate
        ).premium();
    }

    /**
     * Calculates the signed premium adjustment for cancellation. Earned premium
     * becomes the final target, and the previous projected total is subtracted
     * to determine the credit.
     *
     * @param issued the original policy snapshot at version one
     * @param finalizedEndorsements the finalized changes in effective-date order
     * @param cancellationDate the date after the latest change and before expiry
     * @return a negative adjustment for a credit, or zero when the rounded
     *         earned and projected amounts match
     */
    public Money cancellationAdjustment(
            PolicySnapshot issued,
            List<? extends PolicyEndorsement> finalizedEndorsements,
            LocalDate cancellationDate
    ) {
        List<? extends PolicyEndorsement> history =
                List.copyOf(finalizedEndorsements);

        Money earned = earnedPremiumAtCancellation(
                issued,
                history,
                cancellationDate
        );

        Money previousTarget = projectedPremium(issued, history);

        return earned.subtract(previousTarget);
    }

    /** Captures the initial premium and its pricing inputs at issuance. */
    public PremiumCalculation quoteIssuance(PolicySnapshot issued) {
        PolicyTimeline timeline = PolicyTimeline.issue(issued);
        return new PremiumCalculation(
                CALCULATION_VERSION,
                issued.period().startInclusive(),
                Optional.empty(),
                project(timeline)
        );
    }

    /** Quotes a change against the current timeline and records both premium targets. */
    public PremiumCalculation quoteEndorsement(
            PolicyTimeline timeline,
            PolicyEndorsement proposed
    ) {
        PolicyTimeline candidate = timeline.endorse(proposed);
        return new PremiumCalculation(
                CALCULATION_VERSION,
                proposed.effectiveDate(),
                Optional.of(project(timeline)),
                project(candidate)
        );
    }

    /** Quotes cancellation against the current timeline and records the earned target. */
    public PremiumCalculation quoteCancellation(
            PolicyTimeline timeline,
            LocalDate cancellationDate
    ) {
        PolicyTimeline candidate = timeline.cancel(cancellationDate);
        return new PremiumCalculation(
                CALCULATION_VERSION,
                cancellationDate,
                Optional.of(project(timeline)),
                project(candidate)
        );
    }

    private Projection project(PolicyTimeline timeline) {
        return premiumThrough(
                timeline.issued(), timeline.endorsements(), timeline.coveragePeriod().endExclusive()
        );
    }
}
