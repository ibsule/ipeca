package org.ibs.policytransactions.domain.policy;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Ends coverage for one vehicle on the effective date. Ending coverage for
 * the last vehicle requires cancellation of the policy.
 *
 * @param endorsementId the identifier of the change
 * @param before the policy version on which the change is based
 * @param effectiveDate the first day without coverage for the vehicle
 * @param itemId the identifier of the vehicle to remove
 */
public record RemoveVehicleEndorsement(
        UUID endorsementId,
        PolicySnapshot before,
        LocalDate effectiveDate,
        UUID itemId
) implements PolicyEndorsement {

    public RemoveVehicleEndorsement {
        Objects.requireNonNull(endorsementId, "endorsementId");
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(itemId, "itemId");
        before.validateMidtermDate(effectiveDate);

        if (before.vehicles().stream().noneMatch(vehicle -> vehicle.itemId().equals(itemId))) {
            throw new IllegalArgumentException("vehicle not found: " + itemId);
        }
        if (before.vehicles().size() == 1) {
            throw new IllegalArgumentException("removing the last vehicle requires cancellation");
        }
    }

    @Override
    public PolicySnapshot proposedSnapshot() {
        return before.nextVersion(before.vehicles().stream()
                .filter(vehicle -> !vehicle.itemId().equals(itemId))
                .toList());
    }
}
