package org.ibs.policytransactions.domain.premium;

import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.policy.CoveragePeriod;
import org.ibs.policytransactions.domain.policy.InsuredVehicle;
import org.ibs.policytransactions.domain.policy.PolicySnapshot;
import org.ibs.policytransactions.domain.policy.SumInsuredEndorsement;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PremiumTimelineCalculatorTest {

    private final PremiumTimelineCalculator calculator =
            new PremiumTimelineCalculator();

    @Test
    void chargesForAnIncreaseOverTheRemainingTerm() {
        PolicySnapshot issued = issue("7300000.00");
        SumInsuredEndorsement increase =
                change(issued, "2027-04-11", "10950000.00");

        assertEquals(
                Money.of("365000.00"),
                calculator.projectedPremium(issued, List.of())
        );
        assertEquals(
                Money.of("497500.00"),
                calculator.projectedPremium(issued, List.of(increase))
        );
        assertEquals(
                Money.of("132500.00"),
                calculator.endorsementAdjustment(issued, List.of(), increase)
        );
    }

    @Test
    void creditsADecreaseAfterAnEarlierIncrease() {
        PolicySnapshot issued = issue("7300000.00");
        SumInsuredEndorsement increase =
                change(issued, "2027-04-11", "10950000.00");
        SumInsuredEndorsement decrease =
                change(increase.proposedSnapshot(), "2027-07-20", "3650000.00");

        assertEquals(
                Money.of("332500.00"),
                calculator.projectedPremium(issued, List.of(increase, decrease))
        );
        assertEquals(
                Money.of("-165000.00"),
                calculator.endorsementAdjustment(issued, List.of(increase), decrease)
        );
    }

    @Test
    void roundsOnlyAfterCombiningExactSegmentAmounts() {
        PolicySnapshot issued = issue("0.10");
        SumInsuredEndorsement increase =
                change(issued, "2027-04-11", "0.30");

        assertEquals(
                Money.of("0.01"),
                calculator.projectedPremium(issued, List.of(increase))
        );
        assertEquals(
                Money.of("0.00"),
                calculator.endorsementAdjustment(issued, List.of(), increase)
        );
    }

    @Test
    void rejectsAnEndorsementBasedOnAStaleSnapshot() {
        PolicySnapshot issued = issue("7300000.00");
        SumInsuredEndorsement first =
                change(issued, "2027-04-11", "10950000.00");
        SumInsuredEndorsement stale =
                change(issued, "2027-07-20", "3650000.00");

        assertThrows(
                IllegalArgumentException.class,
                () -> calculator.endorsementAdjustment(
                        issued, List.of(first), stale
                )
        );
    }

    @Test
    void rejectsAnEarlierDateEvenWhenTheSnapshotMatches() {
        PolicySnapshot issued = issue("7300000.00");
        SumInsuredEndorsement first =
                change(issued, "2027-04-11", "10950000.00");
        SumInsuredEndorsement earlier =
                change(first.proposedSnapshot(), "2027-04-10", "3650000.00");

        assertThrows(
                IllegalArgumentException.class,
                () -> calculator.endorsementAdjustment(
                        issued, List.of(first), earlier
                )
        );
    }

    @Test
    void cancelsAfterAnIncreaseUsingBothCoverageSegments() {
        PolicySnapshot issued = issue("7300000.00");
        SumInsuredEndorsement increase =
                change(issued, "2027-04-11", "10950000.00");

        List<SumInsuredEndorsement> history = List.of(increase);
        LocalDate cancellationDate = LocalDate.of(2027, 7, 20);

        Money earned = calculator.earnedPremiumAtCancellation(
                issued, history, cancellationDate
        );

        Money adjustment = calculator.cancellationAdjustment(
                issued, history, cancellationDate
        );

        assertEquals(Money.of("250000.00"), earned);
        assertEquals(Money.of("-247500.00"), adjustment);

        Money issueCharge = calculator.projectedPremium(issued, List.of());
        Money endorsementCharge = calculator.endorsementAdjustment(
                issued, List.of(), increase
        );

        assertEquals(
                earned,
                issueCharge.add(endorsementCharge).add(adjustment)
        );
    }

    @Test
    void cancelsAnUnchangedPolicy() {
        PolicySnapshot issued = issue("7300000.00");
        LocalDate cancellationDate = LocalDate.of(2027, 7, 20);

        assertEquals(
                Money.of("200000.00"),
                calculator.earnedPremiumAtCancellation(
                        issued, List.of(), cancellationDate
                )
        );

        assertEquals(
                Money.of("-165000.00"),
                calculator.cancellationAdjustment(
                        issued, List.of(), cancellationDate
                )
        );
    }

    @Test
    void combinesExactSegmentsBeforeRoundingCancellationPremium() {
        PolicySnapshot issued = issue("0.10");
        SumInsuredEndorsement increase =
                change(issued, "2027-04-11", "0.30");

        List<SumInsuredEndorsement> history = List.of(increase);
        LocalDate cancellationDate = LocalDate.of(2027, 7, 20);

        assertEquals(
                Money.of("0.01"),
                calculator.earnedPremiumAtCancellation(
                        issued, history, cancellationDate
                )
        );

        assertEquals(
                Money.of("0.00"),
                calculator.cancellationAdjustment(
                        issued, history, cancellationDate
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2026-12-31",
            "2027-01-01",
            "2027-04-10",
            "2027-04-11",
            "2028-01-01",
            "2028-01-02"
    })
    void rejectsCancellationOutsidePermittedDates(String date) {
        PolicySnapshot issued = issue("7300000.00");
        SumInsuredEndorsement increase =
                change(issued, "2027-04-11", "10950000.00");

        assertThrows(
                IllegalArgumentException.class,
                () -> calculator.cancellationAdjustment(
                        issued,
                        List.of(increase),
                        LocalDate.parse(date)
                )
        );
    }

    private PolicySnapshot issue(String sumInsured) {
        return new PolicySnapshot(
                UUID.randomUUID(),
                1,
                new CoveragePeriod(
                        LocalDate.of(2027, 1, 1),
                        LocalDate.of(2028, 1, 1)
                ),
                List.of(new InsuredVehicle(
                        UUID.randomUUID(), Money.of(sumInsured)
                )),
                new MotorRatingRule("MOTOR-V1", new BigDecimal("0.05"))
        );
    }

    private SumInsuredEndorsement change(
            PolicySnapshot before,
            String effectiveDate,
            String newSumInsured
    ) {
        return new SumInsuredEndorsement(
                UUID.randomUUID(),
                before,
                LocalDate.parse(effectiveDate),
                before.vehicles().getFirst().itemId(),
                Money.of(newSumInsured)
        );
    }
}