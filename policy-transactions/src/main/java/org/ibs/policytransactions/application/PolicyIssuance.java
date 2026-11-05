package org.ibs.policytransactions.application;

import org.ibs.policytransactions.domain.policy.CoveragePeriod;
import org.ibs.policytransactions.domain.policy.InsuredVehicle;
import org.ibs.policytransactions.domain.policy.PolicySnapshot;
import org.ibs.policytransactions.domain.premium.MotorRatingRule;
import org.ibs.policytransactions.domain.premium.PremiumCalculation;
import org.ibs.policytransactions.domain.premium.PremiumTimelineCalculator;
import org.ibs.policytransactions.persistence.PolicyIssuanceStore;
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
 * Accepts issuance requests and saves a version-one candidate with its
 * calculation evidence. A retry returns the operation that first claimed
 * the idempotency key.
 */
@Service
public class PolicyIssuance {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Lagos");
    private final PolicyIssuanceStore store;
    private final Clock clock;
    private final MotorRatingRule ratingRule;
    private final PremiumTimelineCalculator calculator = new PremiumTimelineCalculator();

    public PolicyIssuance(PolicyIssuanceStore store, Clock clock, MotorRatingRule ratingRule) {
        this.store = store;
        this.clock = clock;
        this.ratingRule = ratingRule;
    }

    /** Reserves the request key and persists the candidate in one transaction. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PolicyOperation issue(
            PolicyActor actor, String key, LocalDate effectiveDate, List<InsuredVehicle> vehicles
    ) {
        if (key == null || !key.matches("[!-~]{1,128}")) {
            throw new IllegalArgumentException("Idempotency-Key must contain 1 to 128 visible ASCII characters");
        }
        if (effectiveDate == null || vehicles == null || vehicles.isEmpty()) {
            throw new IllegalArgumentException("An effective date and at least one vehicle are required");
        }

        List<InsuredVehicle> orderedVehicles = vehicles.stream()
                .sorted(Comparator.comparing(InsuredVehicle::itemId))
                .toList();
        String fingerprint = fingerprint(effectiveDate, orderedVehicles);
        UUID operationId = UUID.randomUUID();

        if (!store.claim(actor, key, fingerprint, operationId)) {
            PolicyIssuanceStore.KeyClaim claim = store.existingClaim(actor, key);
            if (!claim.fingerprint().equals(fingerprint)) {
                throw new IdempotencyConflict();
            }
            return store.findOperation(actor, claim.operationId()).orElseThrow();
        }

        Instant acceptedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (!effectiveDate.equals(acceptedAt.atZone(BUSINESS_ZONE).toLocalDate())) {
            throw new IllegalArgumentException("Issuance must take effect on the current Lagos business date");
        }

        PolicySnapshot candidate = new PolicySnapshot(
                UUID.randomUUID(), 1, new CoveragePeriod(effectiveDate, effectiveDate.plusYears(1)),
                orderedVehicles, ratingRule
        );
        PremiumCalculation evidence = calculator.quoteIssuance(candidate);
        PolicyOperation operation = new PolicyOperation(
                operationId, candidate.policyId(), candidate.version(), "PENDING_ACCOUNTING",
                effectiveDate, acceptedAt, evidence.adjustment()
        );
        store.insert(actor, operation, candidate, evidence);
        return operation;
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
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Indicates that an existing issuance key belongs to different request data. */
    public static final class IdempotencyConflict extends RuntimeException {
        public IdempotencyConflict() {
            super("Idempotency-Key was already used for a different issuance request");
        }
    }
}
