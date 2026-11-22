package org.ibs.policytransactions.application;

import org.ibs.policytransactions.domain.policy.AddVehicleEndorsement;
import org.ibs.policytransactions.domain.policy.CoveragePeriod;
import org.ibs.policytransactions.domain.policy.PolicyEndorsement;
import org.ibs.policytransactions.domain.policy.PolicyTimeline;
import org.ibs.policytransactions.domain.policy.RemoveVehicleEndorsement;
import org.ibs.policytransactions.domain.policy.SumInsuredEndorsement;
import org.ibs.policytransactions.domain.policy.InsuredVehicle;
import org.ibs.policytransactions.domain.policy.PolicySnapshot;
import org.ibs.policytransactions.domain.premium.MotorRatingRule;
import org.ibs.policytransactions.domain.premium.PremiumCalculation;
import org.ibs.policytransactions.domain.premium.PremiumTimelineCalculator;
import org.ibs.policytransactions.persistence.PolicyOperationStore;
import org.ibs.policytransactions.persistence.PolicyOperationStore.OwnedPolicy;
import org.ibs.policytransactions.persistence.PolicyOperationStore.StoredVersion;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Accepts policy changes and saves candidates with their pricing evidence. A retry returns the operation that first claimed
 * the idempotency key.
 */
@Service
public class PolicyTransactions {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Lagos");
    private final PolicyOperationStore store;
    private final Clock clock;
    private final MotorRatingRule ratingRule;
    private final PremiumTimelineCalculator calculator = new PremiumTimelineCalculator();

    public PolicyTransactions(PolicyOperationStore store, Clock clock, MotorRatingRule ratingRule) {
        this.store = store;
        this.clock = clock;
        this.ratingRule = ratingRule;
    }

    /** Reserves the request key and persists the candidate in one transaction. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PolicyOperation issue(
            PolicyActor actor, String key, LocalDate effectiveDate, List<InsuredVehicle> vehicles
    ) {
        if (effectiveDate == null || vehicles == null || vehicles.isEmpty()) {
            throw new IllegalArgumentException("An effective date and at least one vehicle are required");
        }

        List<InsuredVehicle> orderedVehicles = vehicles.stream()
                .sorted(Comparator.comparing(InsuredVehicle::itemId))
                .toList();
        String fingerprint = fingerprint(effectiveDate, orderedVehicles);
        UUID operationId = UUID.randomUUID();

        Optional<PolicyOperation> replay = claim(actor, key, fingerprint, operationId);
        if (replay.isPresent()) {
            return replay.orElseThrow();
        }

        Instant acceptedAt = businessTime(effectiveDate);

        PolicySnapshot candidate = new PolicySnapshot(
                UUID.randomUUID(), 1, new CoveragePeriod(effectiveDate, effectiveDate.plusYears(1)),
                orderedVehicles, ratingRule
        );
        PremiumCalculation evidence = calculator.quoteIssuance(candidate);
        PolicyOperation operation = new PolicyOperation(
                operationId, candidate.policyId(), candidate.version(), "PENDING_ACCOUNTING",
                effectiveDate, acceptedAt, evidence.adjustment()
        );
        store.insertPolicy(candidate.policyId());
        store.insertCandidate(actor, operation, candidate, evidence, "ISSUE", null);
        return operation;
    }

    /**
     * Reserves a change against the current authoritative version. A retry
     * resolves before the version, pending-state, and date checks.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PolicyOperation change(PolicyActor actor, String key, UUID policyId, PolicyChange change) {
        UUID operationId = UUID.randomUUID();
        String fingerprint = hash(String.join("\n",
                change.type().name(), policyId.toString(), Long.toString(change.expectedVersion()),
                change.effectiveDate().toString(), String.valueOf(change.itemId()),
                change.sumInsured() == null ? "" : change.sumInsured().amount().toPlainString()
        ));
        Optional<PolicyOperation> replay = claim(actor, key, fingerprint, operationId);
        if (replay.isPresent()) {
            return replay.orElseThrow();
        }

        store.lockPolicy(policyId);
        OwnedPolicy policy = store.findOwnedPolicy(actor, policyId).orElseThrow(PolicyNotFound::new);
        if (policy.authoritativeVersion() == null) {
            throw new ChangeConflict("Policy issuance is awaiting Accounting");
        }
        if (policy.authoritativeVersion() != change.expectedVersion()) {
            throw new ChangeConflict("expectedVersion does not match the authoritative version");
        }
        if (policy.pending()) {
            throw new ChangeConflict("Policy already has a pending operation");
        }

        Instant acceptedAt = businessTime(change.effectiveDate());
        PolicyTimeline timeline = timeline(store.finalizedVersions(policyId, policy.authoritativeVersion()));
        if (timeline.cancellationDate().isPresent()) {
            throw new ChangeConflict("Policy is cancelled");
        }

        PolicySnapshot current = timeline.lastCoveredSnapshot();
        PolicySnapshot candidate;
        PremiumCalculation evidence;
        PolicyEndorsement endorsement = null;

        if (change.type() == PolicyChange.Type.CANCEL) {
            evidence = calculator.quoteCancellation(timeline, change.effectiveDate());
            candidate = new PolicySnapshot(
                    current.policyId(), Math.incrementExact(current.version()),
                    current.period(), current.vehicles(), current.ratingRule()
            );
        } else {
            endorsement = endorsement(operationId, current, change);
            evidence = calculator.quoteEndorsement(timeline, endorsement);
            candidate = endorsement.proposedSnapshot();
        }

        PolicyOperation operation = new PolicyOperation(
                operationId, policyId, candidate.version(), "PENDING_ACCOUNTING",
                change.effectiveDate(), acceptedAt, evidence.adjustment()
        );
        store.insertCandidate(actor, operation, candidate, evidence, change.type().name(), endorsement);
        return operation;
    }

    /** Returns a bounded page of the caller's policies using their latest operation receipts. */
    public List<PolicyOperation> listPolicies(PolicyActor actor, int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new IllegalArgumentException("limit must be between 1 and 100 and offset must be nonnegative");
        }
        return store.listPolicies(actor, limit, offset);
    }

    public PolicyHistory history(PolicyActor actor, UUID policyId) {
        OwnedPolicy policy = store.findOwnedPolicy(actor, policyId).orElseThrow(PolicyNotFound::new);
        List<PolicyHistory.Version> versions = policy.authoritativeVersion() == null
                ? List.of()
                : store.finalizedVersions(policyId, policy.authoritativeVersion()).stream()
                        .map(version -> new PolicyHistory.Version(
                                version.operationType(), version.effectiveDate(), version.snapshot()))
                        .toList();
        return new PolicyHistory(policyId, policy.authoritativeVersion(), policy.pending(), versions);
    }

    private PolicyTimeline timeline(List<StoredVersion> versions) {
        PolicyTimeline timeline = PolicyTimeline.issue(versions.getFirst().snapshot());
        for (StoredVersion version : versions.subList(1, versions.size())) {
            timeline = switch (version.operationType()) {
                case "CHANGE_SUM_INSURED" ->
                        timeline.endorse(store.readEndorsement(version, SumInsuredEndorsement.class));
                case "ADD_VEHICLE" ->
                        timeline.endorse(store.readEndorsement(version, AddVehicleEndorsement.class));
                case "REMOVE_VEHICLE" ->
                        timeline.endorse(store.readEndorsement(version, RemoveVehicleEndorsement.class));
                case "CANCEL" -> timeline.cancel(version.effectiveDate());
                default -> throw new IllegalStateException("Unexpected finalized operation type");
            };
        }
        return timeline;
    }

    private static PolicyEndorsement endorsement(UUID operationId, PolicySnapshot current, PolicyChange change) {
        return switch (change.type()) {
            case CHANGE_SUM_INSURED -> new SumInsuredEndorsement(
                    operationId, current, change.effectiveDate(), change.itemId(), change.sumInsured());
            case ADD_VEHICLE -> new AddVehicleEndorsement(
                    operationId, current, change.effectiveDate(),
                    new InsuredVehicle(change.itemId(), change.sumInsured()));
            case REMOVE_VEHICLE -> new RemoveVehicleEndorsement(
                    operationId, current, change.effectiveDate(), change.itemId());
            case CANCEL -> throw new IllegalArgumentException("Cancellation is not an endorsement");
        };
    }

    private Optional<PolicyOperation> claim(PolicyActor actor, String key, String fingerprint, UUID operationId) {
        if (key == null || !key.matches("[!-~]{1,128}")) {
            throw new IllegalArgumentException("Idempotency-Key must contain 1 to 128 visible ASCII characters");
        }
        if (store.claim(actor, key, fingerprint, operationId)) {
            return Optional.empty();
        }

        PolicyOperationStore.KeyClaim claim = store.existingClaim(actor, key);
        if (!claim.fingerprint().equals(fingerprint)) {
            throw new IdempotencyConflict();
        }
        return Optional.of(store.findOperation(actor, claim.operationId()).orElseThrow());
    }

    private Instant businessTime(LocalDate effectiveDate) {
        LocalDate businessDate = clock.instant().atZone(BUSINESS_ZONE).toLocalDate();
        if (!effectiveDate.equals(businessDate)) {
            throw new IllegalArgumentException("The effective date must be the current Lagos business date");
        }
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public Optional<PolicyOperation> findOperation(PolicyActor actor, UUID operationId) {
        return store.findOperation(actor, operationId);
    }

    private static String fingerprint(LocalDate effectiveDate, List<InsuredVehicle> vehicles) {
        StringBuilder canonical = new StringBuilder(effectiveDate.toString());
        for (InsuredVehicle vehicle : vehicles) {
            canonical.append('\n').append(vehicle.itemId()).append('=')
                    .append(vehicle.sumInsured().amount().toPlainString());
        }
        return hash(canonical.toString());
    }

    private static String hash(String canonical) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Indicates that an existing request key belongs to different request data. */
    public static final class IdempotencyConflict extends RuntimeException {
        public IdempotencyConflict() {
            super("Idempotency-Key was already used for a different policy request");
        }
    }

    /** Indicates a policy whose current state prevents the requested change. */
    public static final class ChangeConflict extends RuntimeException {
        public ChangeConflict(String message) {
            super(message);
        }
    }

    /** Indicates a policy that is absent from the caller's view. */
    public static final class PolicyNotFound extends RuntimeException {
        public PolicyNotFound() {
            super("Policy not found");
        }
    }
}
