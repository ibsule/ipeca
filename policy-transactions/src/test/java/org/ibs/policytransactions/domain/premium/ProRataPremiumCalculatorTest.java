package org.ibs.policytransactions.domain.premium;

import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.policy.CoveragePeriod;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProRataPremiumCalculatorTest {

    private final ProRataPremiumCalculator calculator =
            new ProRataPremiumCalculator();

    private final CoveragePeriod annualPeriod = new CoveragePeriod(
            LocalDate.of(2027, 1, 1),
            LocalDate.of(2028, 1, 1)
    );

    @ParameterizedTest
    @CsvSource({
            "2027-01-01, 0.00,      365000.00",
            "2027-04-11, 100000.00, 265000.00",
            "2027-07-20, 200000.00, 165000.00",
            "2028-01-01, 365000.00, 0.00"
    })
    void allocatesUnchangedAnnualPremium(
            LocalDate measurementDate,
            String expectedEarned,
            String expectedUnearned
    ) {
        Money premium = Money.of("365000.00");

        PremiumBreakdown result = calculator.calculate(
                premium,
                annualPeriod,
                measurementDate
        );

        assertEquals(Money.of(expectedEarned), result.earned());
        assertEquals(Money.of(expectedUnearned), result.unearned());
        assertEquals(premium, result.earned().add(result.unearned()));
    }

    @Test
    void roundsAtTheEndInsteadOfRoundingDailyPremium() {
        CoveragePeriod threeDays = new CoveragePeriod(
                LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 1, 4)
        );

        PremiumBreakdown result = calculator.calculate(
                Money.of("100.00"),
                threeDays,
                LocalDate.of(2027, 1, 3)
        );

        assertEquals(Money.of("66.67"), result.earned());
        assertEquals(Money.of("33.33"), result.unearned());
    }

    @Test
    void allocatesHalfKoboWithoutCreatingExtraMoney() {
        CoveragePeriod twoDays = new CoveragePeriod(
                LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 1, 3)
        );

        PremiumBreakdown result = calculator.calculate(
                Money.of("0.01"),
                twoDays,
                LocalDate.of(2027, 1, 2)
        );

        assertEquals(Money.of("0.01"), result.earned());
        assertEquals(Money.of("0.00"), result.unearned());
        assertEquals(
                Money.of("0.01"),
                result.earned().add(result.unearned())
        );
    }

    @Test
    void usesActualLeapYearLength() {
        CoveragePeriod leapYear = new CoveragePeriod(
                LocalDate.of(2028, 1, 1),
                LocalDate.of(2029, 1, 1)
        );

        PremiumBreakdown result = calculator.calculate(
                Money.of("366000.00"),
                leapYear,
                LocalDate.of(2028, 3, 1)
        );

        assertEquals(Money.of("60000.00"), result.earned());
        assertEquals(Money.of("306000.00"), result.unearned());
    }

    @Test
    void acceptsZeroPremium() {
        PremiumBreakdown result = calculator.calculate(
                Money.of("0.00"),
                annualPeriod,
                LocalDate.of(2027, 7, 20)
        );

        assertEquals(Money.of("0.00"), result.earned());
        assertEquals(Money.of("0.00"), result.unearned());
    }

    @Test
    void rejectsNegativePremium() {
        assertThrows(
                IllegalArgumentException.class,
                () -> calculator.calculate(
                        Money.of("-100.00"),
                        annualPeriod,
                        LocalDate.of(2027, 7, 20)
                )
        );
    }
}