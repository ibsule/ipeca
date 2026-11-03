package org.ibs.policytransactions.domain.policy;

import org.ibs.policytransactions.domain.money.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InsuredVehicleTest {

    @Test
    void retainsItemIdentityAcrossChangedSnapshots() {
        UUID itemId = UUID.randomUUID();

        InsuredVehicle original = new InsuredVehicle(
                itemId,
                Money.of("7300000.00")
        );

        InsuredVehicle changed = new InsuredVehicle(
                original.itemId(),
                Money.of("10950000.00")
        );

        assertEquals(original.itemId(), changed.itemId());
        assertEquals(Money.of("7300000.00"), original.sumInsured());
        assertEquals(Money.of("10950000.00"), changed.sumInsured());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00", "-100.00"})
    void rejectsNonPositiveSumInsured(String amount) {
        assertThrows(
                IllegalArgumentException.class,
                () -> new InsuredVehicle(
                        UUID.randomUUID(),
                        Money.of(amount)
                )
        );
    }
}