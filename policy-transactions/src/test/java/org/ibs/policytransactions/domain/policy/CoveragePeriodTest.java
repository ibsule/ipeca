package org.ibs.policytransactions.domain.policy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoveragePeriodTest {

    private final CoveragePeriod period = new CoveragePeriod(
            LocalDate.of(2027, 1, 1),
            LocalDate.of(2028, 1, 1)
    );

    @Test
    void includesStartAndExcludesEnd() {
        assertFalse(period.contains(LocalDate.of(2026, 12, 31)));
        assertTrue(period.contains(LocalDate.of(2027, 1, 1)));
        assertTrue(period.contains(LocalDate.of(2027, 12, 31)));
        assertFalse(period.contains(LocalDate.of(2028, 1, 1)));
    }

    @ParameterizedTest
    @CsvSource({
            "2027-01-01, 0,   365",
            "2027-04-11, 100, 265",
            "2027-07-20, 200, 165",
            "2028-01-01, 365, 0"
    })
    void countsElapsedAndRemainingDays(
            LocalDate measurementDate,
            long expectedElapsed,
            long expectedRemaining
    ) {
        assertEquals(365, period.totalDays());
        assertEquals(
                expectedElapsed,
                period.elapsedDaysAt(measurementDate)
        );
        assertEquals(
                expectedRemaining,
                period.remainingDaysAt(measurementDate)
        );
        assertEquals(
                period.totalDays(),
                period.elapsedDaysAt(measurementDate)
                        + period.remainingDaysAt(measurementDate)
        );
    }

    @Test
    void includesLeapDayInDayCounts() {
        CoveragePeriod leapYear = new CoveragePeriod(
                LocalDate.of(2028, 1, 1),
                LocalDate.of(2029, 1, 1)
        );

        assertEquals(366, leapYear.totalDays());
        assertEquals(
                60,
                leapYear.elapsedDaysAt(LocalDate.of(2028, 3, 1))
        );
        assertEquals(
                306,
                leapYear.remainingDaysAt(LocalDate.of(2028, 3, 1))
        );
    }

    @ParameterizedTest
    @CsvSource({
            "2027-01-01, 2027-01-01",
            "2027-01-02, 2027-01-01"
    })
    void rejectsEmptyOrReversedPeriods(LocalDate start, LocalDate end) {
        assertThrows(
                IllegalArgumentException.class,
                () -> new CoveragePeriod(start, end)
        );
    }

    @ParameterizedTest
    @CsvSource({
            "2026-12-31",
            "2028-01-02"
    })
    void rejectsMeasurementsOutsidePeriod(LocalDate date) {
        assertThrows(
                IllegalArgumentException.class,
                () -> period.elapsedDaysAt(date)
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> period.remainingDaysAt(date)
        );
    }
}