package org.ibs.policytransactions.domain.premium;

import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.policy.InsuredVehicle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MotorRatingRuleTest {

    @ParameterizedTest
    @CsvSource({
            "7300000.00, 365000.00",
            "10950000.00, 547500.00",
            "0.10, 0.01"
    })
    void calculatesPremiumUsingFivePercentRate(
            String sumInsured,
            String expectedPremium
    ) {
        MotorRatingRule rule = new MotorRatingRule(
                "MOTOR-V1",
                new BigDecimal("0.05")
        );

        InsuredVehicle vehicle = new InsuredVehicle(
                UUID.randomUUID(),
                Money.of(sumInsured)
        );

        assertEquals(
                Money.of(expectedPremium),
                rule.calculateFullTermPremium(vehicle)
        );
    }

    @Test
    void keepsOldRuleUsableAfterIntroducingNewVersion() {
        InsuredVehicle vehicle = new InsuredVehicle(
                UUID.randomUUID(),
                Money.of("7300000.00")
        );

        MotorRatingRule originalRule = new MotorRatingRule(
                "MOTOR-V1",
                new BigDecimal("0.05")
        );

        MotorRatingRule newRule = new MotorRatingRule(
                "MOTOR-V2",
                new BigDecimal("0.06")
        );

        assertEquals(
                Money.of("438000.00"),
                newRule.calculateFullTermPremium(vehicle)
        );
        assertEquals(
                Money.of("365000.00"),
                originalRule.calculateFullTermPremium(vehicle)
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0.01", "1.01", "5"})
    void rejectsRatesOutsideAllowedRange(String rate) {
        assertThrows(
                IllegalArgumentException.class,
                () -> new MotorRatingRule(
                        "MOTOR-V1",
                        new BigDecimal(rate)
                )
        );
    }

    @Test
    void permitsZeroRate() {
        MotorRatingRule rule = new MotorRatingRule(
                "MOTOR-ZERO",
                BigDecimal.ZERO
        );

        InsuredVehicle vehicle = new InsuredVehicle(
                UUID.randomUUID(),
                Money.of("7300000.00")
        );

        assertEquals(
                Money.of("0.00"),
                rule.calculateFullTermPremium(vehicle)
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t"})
    void rejectsBlankVersion(String version) {
        assertThrows(
                IllegalArgumentException.class,
                () -> new MotorRatingRule(
                        version,
                        new BigDecimal("0.05")
                )
        );
    }
}