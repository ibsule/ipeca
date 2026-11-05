package org.ibs.policytransactions.application;

import org.ibs.policytransactions.domain.policy.PolicySnapshot;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The finalized versions visible to the policy owner. The authoritative
 * version is absent while issuance is awaiting Accounting.
 */
public record PolicyHistory(UUID policyId, Long authoritativeVersion, boolean pending, List<Version> versions) {

    public PolicyHistory {
        versions = List.copyOf(versions);
    }

    /** A version and the effective change recorded against it. */
    public record Version(String operationType, LocalDate effectiveDate, PolicySnapshot snapshot) {
    }
}
