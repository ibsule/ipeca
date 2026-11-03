package org.ibs.policytransactions.domain.premium;

import org.ibs.policytransactions.domain.money.Money;

import java.util.Objects;

public record PremiumBreakdown(
        Money earned,
        Money unearned
) {

    public PremiumBreakdown {
        Objects.requireNonNull(earned, "earned must not be null");
        Objects.requireNonNull(unearned, "unearned must not be null");
    }
}