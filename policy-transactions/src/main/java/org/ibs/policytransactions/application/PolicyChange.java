package org.ibs.policytransactions.application;

import org.ibs.policytransactions.domain.money.Money;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The requested change and the authoritative version it is based on.
 * Vehicle additions and sum-insured changes carry an amount.
 */
public record PolicyChange(
        Type type, long expectedVersion, LocalDate effectiveDate, UUID itemId, Money sumInsured
) {
    public PolicyChange {
        if (type == null || effectiveDate == null || expectedVersion < 1) {
            throw new IllegalArgumentException("A change requires a type, effective date, and positive expectedVersion");
        }

        boolean needsVehicle = type != Type.CANCEL;
        boolean needsAmount = type == Type.ADD_VEHICLE || type == Type.CHANGE_SUM_INSURED;
        if (needsVehicle != (itemId != null) || needsAmount != (sumInsured != null)) {
            throw new IllegalArgumentException("Vehicle details must match the requested change type");
        }
    }

    /** The policy changes accepted after issuance. */
    public enum Type {
        CHANGE_SUM_INSURED, ADD_VEHICLE, REMOVE_VEHICLE, CANCEL
    }
}
