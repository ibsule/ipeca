package org.ibs.policytransactions.domain.policy;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * A coverage period that includes its start date and excludes its end date.
 * A period ending on 20 July covers through 19 July. Measuring on 20 July
 * gives the full elapsed day count and zero remaining days.
 *
 * @param startInclusive the first covered day
 * @param endExclusive the first day after coverage, strictly after the start
 */
public record CoveragePeriod(
        LocalDate startInclusive,
        LocalDate endExclusive
) {

    public CoveragePeriod {
        Objects.requireNonNull(
                startInclusive,
                "startInclusive must not be null"
        );
        Objects.requireNonNull(
                endExclusive,
                "endExclusive must not be null"
        );

        if (!endExclusive.isAfter(startInclusive)) {
            throw new IllegalArgumentException(
                    "endExclusive must be after startInclusive"
            );
        }
    }

    public long totalDays() {
        return ChronoUnit.DAYS.between(startInclusive, endExclusive);
    }

    public boolean contains(LocalDate date) {
        Objects.requireNonNull(date, "date must not be null");

        return !date.isBefore(startInclusive)
                && date.isBefore(endExclusive);
    }

    public long elapsedDaysAt(LocalDate date) {
        validateMeasurementDate(date);

        return ChronoUnit.DAYS.between(startInclusive, date);
    }

    public long remainingDaysAt(LocalDate date) {
        return totalDays() - elapsedDaysAt(date);
    }

    private void validateMeasurementDate(LocalDate date) {
        Objects.requireNonNull(date, "date must not be null");

        if (date.isBefore(startInclusive) || date.isAfter(endExclusive)) {
            throw new IllegalArgumentException(
                    "measurement date must be between "
                            + startInclusive + " and " + endExclusive
            );
        }
    }
}