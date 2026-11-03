package org.ibs.policytransactions.domain.policy;

import org.ibs.policytransactions.domain.money.Money;

import java.util.Objects;
import java.util.UUID;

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
