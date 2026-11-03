package org.ibs.policytransactions.domain.premium;

import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.policy.CoveragePeriod;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Splits a fixed premium based on the share of calendar days that have
 * elapsed. Earned premium rounds to the nearest kobo using {@code HALF_UP}.
 * Unearned premium is the difference between the original premium and
 * the rounded earned amount, so the two portions add up to the original.
 */
public final class ProRataPremiumCalculator {

    public PremiumBreakdown calculate(
            Money fullTermPremium,
            CoveragePeriod period,
            LocalDate measurementDate
    ) {
        Objects.requireNonNull(
                fullTermPremium,
                "fullTermPremium must not be null"
        );
        Objects.requireNonNull(period, "period must not be null");

        if (fullTermPremium.amount().signum() < 0) {
            throw new IllegalArgumentException(
                    "fullTermPremium must not be negative"
            );
        }

        long elapsedDays = period.elapsedDaysAt(measurementDate);

        BigDecimal earnedAmount = fullTermPremium.amount()
                .multiply(BigDecimal.valueOf(elapsedDays))
                .divide(
                        BigDecimal.valueOf(period.totalDays()),
                        2,
                        RoundingMode.HALF_UP
                );

        Money earned = new Money(earnedAmount);
        Money unearned = fullTermPremium.subtract(earned);

        return new PremiumBreakdown(earned, unearned);
    }
}