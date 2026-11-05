package org.ibs.policytransactions.domain.premium;

import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.policy.CoveragePeriod;
import org.ibs.policytransactions.domain.policy.PolicySnapshot;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The pricing evidence for a policy transaction. Each projection captures
 * the inputs and rounded result used to derive the signed adjustment.
 *
 * @param calculationVersion the version of the pricing algorithm
 * @param effectiveDate the date on which the transaction changes coverage
 * @param previous the premium target before the change, empty for issuance
 * @param proposed the new premium target, limited to earned coverage on cancellation
 */
public record PremiumCalculation(
        String calculationVersion,
        LocalDate effectiveDate,
        Optional<Projection> previous,
        Projection proposed
) {
    public PremiumCalculation {
        Objects.requireNonNull(calculationVersion, "calculationVersion");
        Objects.requireNonNull(effectiveDate, "effectiveDate");
        Objects.requireNonNull(previous, "previous");
        Objects.requireNonNull(proposed, "proposed");
    }

    /** Returns the amount to post, with credits expressed as negative amounts. */
    public Money adjustment() {
        return previous
                .map(projection -> proposed.premium().subtract(projection.premium()))
                .orElse(proposed.premium());
    }

    /**
     * A priced sequence of coverage segments. The denominator comes from
     * the original policy term even when cancellation shortens coverage.
     *
     * @param originalTermDays the original term's day count
     * @param roundingMode the rounding applied after combining segments
     * @param segments the priced segments in effective-date order
     * @param premium the rounded NGN premium target
     */
    public record Projection(
            long originalTermDays,
            RoundingMode roundingMode,
            List<Segment> segments,
            Money premium
    ) {
        public Projection {
            Objects.requireNonNull(roundingMode, "roundingMode");
            segments = List.copyOf(segments);
            Objects.requireNonNull(premium, "premium");
        }
    }

    /**
     * The exact price basis and coverage interval for one policy snapshot.
     * The snapshot retains the insured values and the pinned rating rule.
     *
     * @param snapshot the policy version in effect during this segment
     * @param period the segment's inclusive start and exclusive end
     * @param exactFullTermPremium the unrounded full-term price of the snapshot
     */
    public record Segment(
            PolicySnapshot snapshot,
            CoveragePeriod period,
            BigDecimal exactFullTermPremium
    ) {
        public Segment {
            Objects.requireNonNull(snapshot, "snapshot");
            Objects.requireNonNull(period, "period");
            Objects.requireNonNull(exactFullTermPremium, "exactFullTermPremium");
        }

        public long days() {
            return period.totalDays();
        }
    }
}
