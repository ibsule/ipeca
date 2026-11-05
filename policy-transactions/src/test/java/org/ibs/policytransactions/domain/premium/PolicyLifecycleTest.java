package org.ibs.policytransactions.domain.premium;

import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.policy.AddVehicleEndorsement;
import org.ibs.policytransactions.domain.policy.CoveragePeriod;
import org.ibs.policytransactions.domain.policy.InsuredVehicle;
import org.ibs.policytransactions.domain.policy.PolicySnapshot;
import org.ibs.policytransactions.domain.policy.PolicyTimeline;
import org.ibs.policytransactions.domain.policy.RemoveVehicleEndorsement;
import org.ibs.policytransactions.domain.policy.SumInsuredEndorsement;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PolicyLifecycleTest {

    private final PremiumTimelineCalculator calculator = new PremiumTimelineCalculator();
    private final LocalDate aprilChange = LocalDate.of(2027, 4, 11);
    private final LocalDate julyChange = LocalDate.of(2027, 7, 20);
    private final InsuredVehicle originalVehicle =
            new InsuredVehicle(UUID.randomUUID(), Money.of("7300000.00"));
    private final PolicySnapshot issued = new PolicySnapshot(
            UUID.randomUUID(),
            1,
            new CoveragePeriod(LocalDate.of(2027, 1, 1), LocalDate.of(2028, 1, 1)),
            List.of(originalVehicle),
            new MotorRatingRule("MOTOR-V1", new BigDecimal("0.05"))
    );

    @Test
    void quotesTheReferenceLifecycleAndRetainsReproducibleCancellationInputs() {
        PolicyTimeline policy = PolicyTimeline.issue(issued);
        SumInsuredEndorsement increase = new SumInsuredEndorsement(
                UUID.randomUUID(), issued, aprilChange,
                originalVehicle.itemId(), Money.of("10950000.00")
        );

        PremiumCalculation issuance = calculator.quoteIssuance(issued);
        PremiumCalculation endorsement = calculator.quoteEndorsement(policy, increase);
        PolicyTimeline endorsed = policy.endorse(increase);
        PremiumCalculation cancellation = calculator.quoteCancellation(endorsed, julyChange);

        assertEquals(Money.of("365000.00"), issuance.adjustment());
        assertTrue(issuance.previous().isEmpty());
        assertEquals(issuance.proposed(), endorsement.previous().orElseThrow());
        assertEquals(Money.of("132500.00"), endorsement.adjustment());
        assertEquals(endorsement.proposed(), cancellation.previous().orElseThrow());
        assertEquals(Money.of("497500.00"), cancellation.previous().orElseThrow().premium());
        assertEquals(Money.of("-247500.00"), cancellation.adjustment());

        PremiumCalculation.Projection earned = cancellation.proposed();
        assertEquals(Money.of("250000.00"), earned.premium());
        assertEquals(julyChange, cancellation.effectiveDate());
        assertEquals("timeline-v1", cancellation.calculationVersion());
        assertEquals(365, earned.originalTermDays());
        assertEquals(RoundingMode.HALF_UP, earned.roundingMode());
        assertEquals(List.of(100L, 100L),
                earned.segments().stream().map(PremiumCalculation.Segment::days).toList());
        assertEquals(issued, earned.segments().getFirst().snapshot());
        assertEquals(endorsed.lastCoveredSnapshot(), earned.segments().getLast().snapshot());
        assertEquals(new BigDecimal("547500.0000"),
                earned.segments().getLast().exactFullTermPremium());
        assertEquals(julyChange, earned.segments().getLast().period().endExclusive());

        assertEquals(earned.premium(),
                issuance.adjustment().add(endorsement.adjustment()).add(cancellation.adjustment()));
    }

    @Test
    void cancellationClosesCoverageAndRejectsFurtherChanges() {
        PolicyTimeline policy = PolicyTimeline.issue(issued);
        SumInsuredEndorsement increase = new SumInsuredEndorsement(
                UUID.randomUUID(), issued, aprilChange,
                originalVehicle.itemId(), Money.of("10950000.00")
        );
        PolicyTimeline endorsed = policy.endorse(increase);
        assertThrows(IllegalArgumentException.class, () -> endorsed.cancel(aprilChange));

        PolicyTimeline cancelled = endorsed.cancel(julyChange);

        assertTrue(endorsed.cancellationDate().isEmpty());
        assertEquals(julyChange, cancelled.cancellationDate().orElseThrow());
        assertEquals(endorsed.lastCoveredSnapshot(), cancelled.lastCoveredSnapshot());
        assertEquals(issued.period(), cancelled.lastCoveredSnapshot().period());
        assertTrue(cancelled.coveragePeriod().contains(julyChange.minusDays(1)));
        assertFalse(cancelled.coveragePeriod().contains(julyChange));

        AddVehicleEndorsement laterChange = new AddVehicleEndorsement(
                UUID.randomUUID(), cancelled.lastCoveredSnapshot(), julyChange.plusDays(1),
                new InsuredVehicle(UUID.randomUUID(), Money.of("3650000.00"))
        );
        assertThrows(IllegalStateException.class, () -> cancelled.endorse(laterChange));
        assertThrows(IllegalStateException.class, () -> calculator.quoteEndorsement(cancelled, laterChange));
        assertThrows(IllegalStateException.class, () -> cancelled.cancel(julyChange.plusDays(1)));
    }

    @Test
    void addingAndRemovingAVehiclePricesOnlyItsCoveredDays() {
        PolicyTimeline policy = PolicyTimeline.issue(issued);
        InsuredVehicle additional = new InsuredVehicle(UUID.randomUUID(), Money.of("3650000.00"));
        AddVehicleEndorsement add = new AddVehicleEndorsement(
                UUID.randomUUID(), issued, aprilChange, additional
        );
        PolicyTimeline expanded = policy.endorse(add);

        RemoveVehicleEndorsement remove = new RemoveVehicleEndorsement(
                UUID.randomUUID(), expanded.lastCoveredSnapshot(), julyChange, additional.itemId()
        );

        assertEquals(Money.of("132500.00"), calculator.quoteEndorsement(policy, add).adjustment());
        PremiumCalculation removal = calculator.quoteEndorsement(expanded, remove);
        assertEquals(Money.of("-82500.00"), removal.adjustment());
        assertEquals(Money.of("415000.00"), removal.proposed().premium());
        assertEquals(List.of(originalVehicle), expanded.endorse(remove).lastCoveredSnapshot().vehicles());
        assertEquals(List.of(originalVehicle, additional), expanded.lastCoveredSnapshot().vehicles());
    }

    @Test
    void rejectsDuplicateAdditionsUnknownRemovalsAndRemovalOfTheLastVehicle() {
        assertThrows(IllegalArgumentException.class, () -> new AddVehicleEndorsement(
                UUID.randomUUID(), issued, aprilChange, originalVehicle
        ));
        assertThrows(IllegalArgumentException.class, () -> new RemoveVehicleEndorsement(
                UUID.randomUUID(), issued, aprilChange, UUID.randomUUID()
        ));
        assertThrows(IllegalArgumentException.class, () -> new RemoveVehicleEndorsement(
                UUID.randomUUID(), issued, aprilChange, originalVehicle.itemId()
        ));
    }
}
