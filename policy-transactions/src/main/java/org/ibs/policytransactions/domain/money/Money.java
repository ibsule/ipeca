package org.ibs.policytransactions.domain.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * A signed amount in Nigerian naira. Amounts have two decimal places,
 * so {@code 100} and {@code 100.00} compare equal. Construction rejects
 * fractions of a kobo to keep rounding explicit in the calculation.
 *
 * @param amount the amount in naira, expressed in whole kobos
 */
public record Money(BigDecimal amount) {

    public Money {
        Objects.requireNonNull(amount, "amount must not be null");

        amount = amount.setScale(2, RoundingMode.UNNECESSARY);
    }

    public static Money of(String amount) {
        return new Money(new BigDecimal(amount));
    }

    public Money add(Money other) {
        Objects.requireNonNull(other, "other must not be null");

        return new Money(amount.add(other.amount));
    }

    public Money subtract(Money other) {
        Objects.requireNonNull(other, "other must not be null");

        return new Money(amount.subtract(other.amount));
    }
}
