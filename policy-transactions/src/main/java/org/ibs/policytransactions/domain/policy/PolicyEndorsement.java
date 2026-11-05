package org.ibs.policytransactions.domain.policy;

import java.time.LocalDate;
import java.util.UUID;

/**
 * A change to vehicle coverage that starts a new policy version on its
 * effective date.
 */
public sealed interface PolicyEndorsement permits SumInsuredEndorsement,
        AddVehicleEndorsement, RemoveVehicleEndorsement {

    UUID endorsementId();

    PolicySnapshot before();

    LocalDate effectiveDate();

    PolicySnapshot proposedSnapshot();

    /**
     * Checks that the endorsement can follow the given version and date.
     */
    default void validateAgainst(PolicySnapshot current, LocalDate latestDate) {
        if (!before().equals(current)) {
            throw new IllegalArgumentException(
                    "endorsement must start from the current snapshot"
            );
        }
        if (!effectiveDate().isAfter(latestDate)) {
            throw new IllegalArgumentException(
                    "endorsement dates must be strictly increasing"
            );
        }
    }
}
