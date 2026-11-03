package org.ibs.policytransactions.domain.premium;

import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.policy.InsuredVehicle;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

public record MotorRatingRule(
        String version,
        BigDecimal rate
) {

    public MotorRatingRule {
        Objects.requireNonNull(version, "version must not be null");
        Objects.requireNonNull(rate, "rate must not be null");

        version = version.strip();

        if (version.isEmpty()) {
            throw new IllegalArgumentException(
                    "version must not be blank"
            );
        }

        if (rate.signum() < 0 || rate.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException(
                    "rate must be between 0 and 1"
            );
        }
    }

    public Money calculateFullTermPremium(InsuredVehicle vehicle) {
        Objects.requireNonNull(vehicle, "vehicle must not be null");

        return calculateFullTermPremium(List.of(vehicle));
    }

    public Money calculateFullTermPremium(List<InsuredVehicle> vehicles) {
        Objects.requireNonNull(vehicles, "vehicles must not be null");

        if (vehicles.isEmpty()) {
            throw new IllegalArgumentException("at least one vehicle is required");
        }

        BigDecimal totalSumInsured = BigDecimal.ZERO;

        for (InsuredVehicle vehicle: vehicles) {
            Objects.requireNonNull(vehicle, "vehicle must not be null");

            totalSumInsured = totalSumInsured.add(
                    vehicle.sumInsured().amount()
            );
        }

        BigDecimal premium = totalSumInsured.multiply(rate).setScale(2, RoundingMode.HALF_UP);

        return new Money(premium);
    }
}