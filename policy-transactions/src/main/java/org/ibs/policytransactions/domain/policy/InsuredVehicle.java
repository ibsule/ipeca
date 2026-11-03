package org.ibs.policytransactions.domain.policy;

import org.ibs.policytransactions.domain.money.Money;

import java.util.Objects;
import java.util.UUID;

/**
 * A vehicle as it appears in one policy version. The item ID stays the
 * same across versions when an endorsement changes the sum insured.
 *
 * @param itemId the vehicle's identifier within the policy
 * @param sumInsured the positive insured amount used for rating
 */
public record InsuredVehicle(
        UUID itemId,
        Money sumInsured
) {

    public InsuredVehicle {
        Objects.requireNonNull(itemId, "itemId must not be null");
        Objects.requireNonNull(sumInsured, "sum Insured must not be null");

        if (sumInsured.amount().signum() <= 0) {
            throw new IllegalArgumentException(
                    "sumInsured must be positive"
            );
        }
    }
}
