package org.ibs.policytransactions.domain.money;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class MoneyTest {

    @Test
    void normalizesEquivalenceAmounts() {
        Money money = Money.of("100");

        assertEquals(new BigDecimal("100.00"), money.amount());
        assertEquals(Money.of("100.00"), money);
    }

    @Test
    void addsDecimalAmountsExactly() {
        Money result = Money.of("0.10").add(Money.of("0.20"));

        assertEquals(Money.of("0.30"), result);
    }

    @Test
    void subtractsCancellationCreditFromCharges() {
        Money charged = Money.of("497500.00");
        Money cancellationCredit = Money.of("247500.00");

        Money remaining = charged.subtract(cancellationCredit);

        assertEquals(Money.of("250000.00"), remaining);
        assertEquals(Money.of("497500.00"), charged);
    }

    @Test
    void permitsNegativeBalances() {
        Money balance = Money.of("100.00").subtract(Money.of("150.00"));

        assertEquals(Money.of("-50.00"), balance);
    }

    @Test
    void rejectsAmountsRequiringRounding() {
        assertThrows(
                ArithmeticException.class,
                () -> Money.of("100.001")
        );
    }
}