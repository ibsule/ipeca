package org.ibs.policytransactions.domain.policy;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * A coverage interval with an inclusive start and an exclusive end.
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