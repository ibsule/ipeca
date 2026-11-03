package org.ibs.policytransactions.domain.policy;

import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.premium.MotorRatingRule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PolicySnapshotTest {

    private final CoveragePeriod annualPeriod = new CoveragePeriod(
            LocalDate.of(2027, 1, 1),
            LocalDate.of(2028, 1, 1)
    );

    private final MotorRatingRule rule = new MotorRatingRule(
            "MOTOR-V1",
            new BigDecimal("0.05")
    );

    @Test
    void pricesAllVehiclesUsingPinnedRule() {
        PolicySnapshot policy = snapshot(List.of(
                vehicle("7300000.00"),
                vehicle("10950000.00")
        ));

        assertEquals(Money.of("912500.00"), policy.fullTermPremium());
        assertEquals("MOTOR-V1", policy.ratingRule().version());
        assertEquals(new BigDecimal("0.05"), policy.ratingRule().rate());
    }

    @Test
    void roundsOnceAcrossAllVehicles() {
        PolicySnapshot policy = snapshot(List.of(
                vehicle("0.10"),
                vehicle("0.10")
        ));

        assertEquals(Money.of("0.01"), policy.fullTermPremium());
    }

    @Test
    void protectsVehicleCollectionFromMutation() {
        List<InsuredVehicle> suppliedVehicles = new ArrayList<>();
        suppliedVehicles.add(vehicle("7300000.00"));

        PolicySnapshot policy = snapshot(suppliedVehicles);

        suppliedVehicles.clear();

        assertEquals(1, policy.vehicles().size());
        assertEquals(Money.of("365000.00"), policy.fullTermPremium());

        assertThrows(
                UnsupportedOperationException.class,
                () -> policy.vehicles().clear()
        );
    }

    @Test
    void rejectsDuplicateVehicleIdentity() {
        UUID itemId = UUID.randomUUID();

        List<InsuredVehicle> vehicles = List.of(
                new InsuredVehicle(itemId, Money.of("7300000.00")),
                new InsuredVehicle(itemId, Money.of("10950000.00"))
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> snapshot(vehicles)
        );
    }

    @Test
    void rejectsPolicyWithoutVehicles() {
        assertThrows(
                IllegalArgumentException.class,
                () -> snapshot(List.of())
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void rejectsNonPositiveVersions(long version) {
        assertThrows(
                IllegalArgumentException.class,
                () -> new PolicySnapshot(
                        UUID.randomUUID(),
                        version,
                        annualPeriod,
                        List.of(vehicle("7300000.00")),
                        rule
                )
        );
    }

    @Test
    void rejectsNonAnnualTerm() {
        CoveragePeriod shortTerm = new CoveragePeriod(
                LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 7, 1)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new PolicySnapshot(
                        UUID.randomUUID(),
                        1,
                        shortTerm,
                        List.of(vehicle("7300000.00")),
                        rule
                )
        );
    }

    @Test
    void acceptsAnnualTermContainingLeapDay() {
        CoveragePeriod leapYear = new CoveragePeriod(
                LocalDate.of(2028, 1, 1),
                LocalDate.of(2029, 1, 1)
        );

        PolicySnapshot policy = new PolicySnapshot(
                UUID.randomUUID(),
                1,
                leapYear,
                List.of(vehicle("7300000.00")),
                rule
        );

        assertEquals(366, policy.period().totalDays());
        assertEquals(Money.of("365000.00"), policy.fullTermPremium());
    }

    private PolicySnapshot snapshot(List<InsuredVehicle> vehicles) {
        return new PolicySnapshot(
                UUID.randomUUID(),
                1,
                annualPeriod,
                vehicles,
                rule
        );
    }

    private InsuredVehicle vehicle(String sumInsured) {
        return new InsuredVehicle(
                UUID.randomUUID(),
                Money.of(sumInsured)
        );
    }
}