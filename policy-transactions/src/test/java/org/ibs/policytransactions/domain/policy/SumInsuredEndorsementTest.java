package org.ibs.policytransactions.domain.policy;

import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.premium.MotorRatingRule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SumInsuredEndorsementTest {

    private final UUID targetItemId = UUID.randomUUID();

    private final InsuredVehicle targetVehicle = new InsuredVehicle(
            targetItemId,
            Money.of("7300000.00")
    );

    private final PolicySnapshot original = new PolicySnapshot(
            UUID.randomUUID(),
            1,
            new CoveragePeriod(
                    LocalDate.of(2027, 1, 1),
                    LocalDate.of(2028, 1, 1)
            ),
            List.of(targetVehicle),
            new MotorRatingRule(
                    "MOTOR-V1",
                    new BigDecimal("0.05")
            )
    );

    @ParameterizedTest
    @CsvSource({
            "10950000.00, 547500.00",
            "3650000.00, 182500.00"
    })
    void proposesIncreaseOrDecreaseWithoutChangingOriginal(
            String newSumInsured,
            String expectedFullTermPremium
    ) {
        SumInsuredEndorsement endorsement = endorsement(
                LocalDate.of(2027, 4, 11),
                targetItemId,
                newSumInsured
        );

        PolicySnapshot proposed = endorsement.proposedSnapshot();

        assertEquals(original.policyId(), proposed.policyId());
        assertEquals(2, proposed.version());
        assertEquals(original.period(), proposed.period());
        assertEquals(original.ratingRule(), proposed.ratingRule());

        assertEquals(targetItemId, proposed.vehicles().getFirst().itemId());
        assertEquals(
                Money.of(newSumInsured),
                proposed.vehicles().getFirst().sumInsured()
        );
        assertEquals(
                Money.of(expectedFullTermPremium),
                proposed.fullTermPremium()
        );

        assertEquals(1, original.version());
        assertEquals(
                Money.of("7300000.00"),
                original.vehicles().getFirst().sumInsured()
        );
        assertEquals(original, endorsement.before());
        assertEquals(
                LocalDate.of(2027, 4, 11),
                endorsement.effectiveDate()
        );
    }

    @Test
    void leavesOtherVehiclesUnchanged() {
        InsuredVehicle otherVehicle = new InsuredVehicle(
                UUID.randomUUID(),
                Money.of("2000000.00")
        );

        PolicySnapshot twoVehiclePolicy = new PolicySnapshot(
                original.policyId(),
                original.version(),
                original.period(),
                List.of(targetVehicle, otherVehicle),
                original.ratingRule()
        );

        SumInsuredEndorsement endorsement = new SumInsuredEndorsement(
                UUID.randomUUID(),
                twoVehiclePolicy,
                LocalDate.of(2027, 4, 11),
                targetItemId,
                Money.of("10950000.00")
        );

        PolicySnapshot proposed = endorsement.proposedSnapshot();

        assertEquals(2, proposed.vehicles().size());
        assertEquals(otherVehicle, proposed.vehicles().get(1));
    }

    @Test
    void rejectsUnknownVehicle() {
        assertThrows(
                IllegalArgumentException.class,
                () -> endorsement(
                        LocalDate.of(2027, 4, 11),
                        UUID.randomUUID(),
                        "10950000.00"
                )
        );
    }

    @Test
    void rejectsUnchangedSumInsured() {
        assertThrows(
                IllegalArgumentException.class,
                () -> endorsement(
                        LocalDate.of(2027, 4, 11),
                        targetItemId,
                        "7300000.00"
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00", "-100.00"})
    void rejectsNonPositiveSumInsured(String amount) {
        assertThrows(
                IllegalArgumentException.class,
                () -> endorsement(
                        LocalDate.of(2027, 4, 11),
                        targetItemId,
                        amount
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2026-12-31",
            "2027-01-01",
            "2028-01-01",
            "2028-01-02"
    })
    void rejectsEffectiveDateOutsidePermittedBoundaries(String date) {
        assertThrows(
                IllegalArgumentException.class,
                () -> endorsement(
                        LocalDate.parse(date),
                        targetItemId,
                        "10950000.00"
                )
        );
    }

    private SumInsuredEndorsement endorsement(
            LocalDate effectiveDate,
            UUID itemId,
            String newSumInsured
    ) {
        return new SumInsuredEndorsement(
                UUID.randomUUID(),
                original,
                effectiveDate,
                itemId,
                Money.of(newSumInsured)
        );
    }
}