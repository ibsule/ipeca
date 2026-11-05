package org.ibs.policytransactions.domain.policy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The ordered coverage history of one policy. A cancellation ends coverage
 * on its effective date and retains the original term and last covered
 * snapshot for audit and pricing.
 *
 * <p>Each transition produces a new timeline. The application workflow
 * decides when that timeline becomes authoritative.
 */
public final class PolicyTimeline {

    private final PolicySnapshot issued;
    private final List<PolicyEndorsement> endorsements;
    private final LocalDate cancellationDate;

    private PolicyTimeline(
            PolicySnapshot issued,
            List<PolicyEndorsement> endorsements,
            LocalDate cancellationDate
    ) {
        this.issued = issued;
        this.endorsements = List.copyOf(endorsements);
        this.cancellationDate = cancellationDate;
    }

    /** Starts a timeline with the original version-one snapshot. */
    public static PolicyTimeline issue(PolicySnapshot issued) {
        Objects.requireNonNull(issued, "issued");
        if (issued.version() != 1) {
            throw new IllegalArgumentException("timeline must begin with policy version 1");
        }
        return new PolicyTimeline(issued, List.of(), null);
    }

    /** Appends an endorsement based on the latest covered version. */
    public PolicyTimeline endorse(PolicyEndorsement endorsement) {
        requireOpen();
        Objects.requireNonNull(endorsement, "endorsement");
        endorsement.validateAgainst(lastCoveredSnapshot(), latestChangeDate());

        List<PolicyEndorsement> history = new ArrayList<>(endorsements);
        history.add(endorsement);
        return new PolicyTimeline(issued, history, null);
    }

    /** Ends coverage after the latest change and before original expiry. */
    public PolicyTimeline cancel(LocalDate effectiveDate) {
        requireOpen();
        issued.validateMidtermDate(effectiveDate);
        if (!effectiveDate.isAfter(latestChangeDate())) {
            throw new IllegalArgumentException("cancellation must be after the latest change");
        }
        return new PolicyTimeline(issued, endorsements, effectiveDate);
    }

    public PolicySnapshot issued() {
        return issued;
    }

    public List<PolicyEndorsement> endorsements() {
        return endorsements;
    }

    public PolicySnapshot lastCoveredSnapshot() {
        return endorsements.isEmpty() ? issued : endorsements.getLast().proposedSnapshot();
    }

    public Optional<LocalDate> cancellationDate() {
        return Optional.ofNullable(cancellationDate);
    }

    /** Returns the covered interval, shortened to the cancellation date when present. */
    public CoveragePeriod coveragePeriod() {
        return cancellationDate == null
                ? issued.period()
                : new CoveragePeriod(issued.period().startInclusive(), cancellationDate);
    }

    private LocalDate latestChangeDate() {
        return endorsements.isEmpty()
                ? issued.period().startInclusive()
                : endorsements.getLast().effectiveDate();
    }

    private void requireOpen() {
        if (cancellationDate != null) {
            throw new IllegalStateException("policy is cancelled");
        }
    }
}
