package org.ibs.policytransactions.domain.policy;

import org.ibs.policytransactions.domain.money.Money;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A proposed change to one vehicle's sum insured from the start of the
 * effective date. {@link #proposedSnapshot()} produces the next policy
 * version with the same policy ID, term, and rating rule.
 *
 * @param endorsementId the identifier of the proposed change
 * @param before the policy version on which the proposal is based
 * @param effectiveDate the first day under the proposed terms, strictly
 *        after inception and before expiry
 * @param itemId the existing vehicle to update
 * @param newSumInsured a positive amount different from the current amount
 */
public record SumInsuredEndorsement(
        UUID endorsementId,
        PolicySnapshot before,
        LocalDate effectiveDate,
        UUID itemId,
        Money newSumInsured
) {

    public SumInsuredEndorsement {
        Objects.requireNonNull(
                endorsementId,
                "endorsementId must not be null"
        );
        Objects.requireNonNull(before, "before must not be null");
        Objects.requireNonNull(
                effectiveDate,
                "effectiveDate must not be null"
        );
        Objects.requireNonNull(itemId, "itemId must not be null");
        Objects.requireNonNull(
                newSumInsured,
                "newSumInsured must not be null"
        );

        if (!effectiveDate.isAfter(before.period().startInclusive())
                || !before.period().contains(effectiveDate)) {
            throw new IllegalArgumentException(
                    "effectiveDate must be after policy start "
                            + "and before policy expiry"
            );
        }

        if (newSumInsured.amount().signum() <= 0) {
            throw new IllegalArgumentException(
                    "newSumInsured must be positive"
            );
        }

        InsuredVehicle existingVehicle = before.vehicles().stream()
                .filter(vehicle -> vehicle.itemId().equals(itemId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "vehicle not found: " + itemId
                ));

        if (existingVehicle.sumInsured().equals(newSumInsured)) {
            throw new IllegalArgumentException(
                    "newSumInsured must differ from current sum insured"
            );
        }
    }

    public PolicySnapshot proposedSnapshot() {
        List<InsuredVehicle> updatedVehicles = before.vehicles().stream()
                .map(vehicle -> vehicle.itemId().equals(itemId)
                        ? new InsuredVehicle(itemId, newSumInsured)
                        : vehicle)
                .toList();

        return new PolicySnapshot(
                before.policyId(),
                Math.incrementExact(before.version()),
                before.period(),
                updatedVehicles,
                before.ratingRule()
        );
    }
}