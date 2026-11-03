package org.ibs.policytransactions.domain.premium;

import org.ibs.policytransactions.domain.money.Money;

import java.util.Objects;

/**
 * The split between premium earned before a measurement date and premium
 * allocated to the remaining coverage.
 *
 * @param earned the premium allocated to elapsed coverage
 * @param unearned the premium allocated to the remaining days
 */
public record PremiumBreakdown(
        Money earned,
        Money unearned
) {

    public PremiumBreakdown {
        Objects.requireNonNull(earned, "earned must not be null");
        Objects.requireNonNull(unearned, "unearned must not be null");
    }
}