package org.ibs.policytransactions.domain.policy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Adds a vehicle to the policy from the effective date.
 *
 * @param endorsementId the identifier of the change
 * @param before the policy version on which the change is based
 * @param effectiveDate the first day the new vehicle is covered
 * @param vehicle the vehicle to add, with an item ID absent from the snapshot
 */
public record AddVehicleEndorsement(
        UUID endorsementId,
        PolicySnapshot before,
        LocalDate effectiveDate,
        InsuredVehicle vehicle
) implements PolicyEndorsement {

    public AddVehicleEndorsement {
        Objects.requireNonNull(endorsementId, "endorsementId");
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(vehicle, "vehicle");
        before.validateMidtermDate(effectiveDate);

        if (before.vehicles().stream()
                .anyMatch(existing -> existing.itemId().equals(vehicle.itemId()))) {
            throw new IllegalArgumentException("vehicle already exists: " + vehicle.itemId());
        }
    }

    @Override
    public PolicySnapshot proposedSnapshot() {
        List<InsuredVehicle> vehicles = new ArrayList<>(before.vehicles());
        vehicles.add(vehicle);
        return before.nextVersion(vehicles);
    }
}
