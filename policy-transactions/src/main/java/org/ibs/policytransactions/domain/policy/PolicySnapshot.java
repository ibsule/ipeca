package org.ibs.policytransactions.domain.policy;

import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.premium.MotorRatingRule;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The coverage and pricing inputs for one policy version. Each snapshot
 * carries the original term and pinned rating rule so its premium can be
 * reproduced later. A defensive copy of the vehicle list protects the
 * snapshot from subsequent changes to the supplied list.
 *
 * @param policyId the identifier shared by all versions of the policy
 * @param version the version number, starting at one
 * @param period the original term, ending one calendar year after inception
 * @param vehicles the nonempty list of insured vehicles with unique item IDs
 * @param ratingRule the rule pinned to the policy
 */
public record PolicySnapshot(
        UUID policyId,
        long version,
        CoveragePeriod period,
        List<InsuredVehicle> vehicles,
        MotorRatingRule ratingRule
) {

    public PolicySnapshot {
        Objects.requireNonNull(policyId, "policyId must not be null");
        Objects.requireNonNull(period, "period must not be null");
        Objects.requireNonNull(vehicles, "vehicles must not be null");
        Objects.requireNonNull(ratingRule, "ratingRule must not be null");

        if (version < 1) {
            throw new IllegalArgumentException(
                    "version must be at least 1"
            );
        }

        if (!period.endExclusive().equals(
                period.startInclusive().plusYears(1)
        )) {
            throw new IllegalArgumentException(
                    "policy term must be one calendar year"
            );
        }

        vehicles = List.copyOf(vehicles);

        if (vehicles.isEmpty()) {
            throw new IllegalArgumentException(
                    "policy must contain at least one vehicle"
            );
        }

        Set<UUID> itemIds = new HashSet<>();

        for (InsuredVehicle vehicle : vehicles) {
            if (!itemIds.add(vehicle.itemId())) {
                throw new IllegalArgumentException(
                        "duplicate vehicle itemId: " + vehicle.itemId()
                );
            }
        }
    }

    public Money fullTermPremium() {
        return ratingRule.calculateFullTermPremium(vehicles);
    }

    void validateMidtermDate(LocalDate effectiveDate) {
        Objects.requireNonNull(effectiveDate, "effectiveDate");
        if (!effectiveDate.isAfter(period.startInclusive()) || !period.contains(effectiveDate)) {
            throw new IllegalArgumentException(
                    "effectiveDate must be after policy start and before policy expiry"
            );
        }
    }

    PolicySnapshot nextVersion(List<InsuredVehicle> updatedVehicles) {
        return new PolicySnapshot(
                policyId, Math.incrementExact(version), period, updatedVehicles, ratingRule
        );
    }
}
