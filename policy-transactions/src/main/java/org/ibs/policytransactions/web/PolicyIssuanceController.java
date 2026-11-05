package org.ibs.policytransactions.web;

import org.ibs.policytransactions.application.PolicyActor;
import org.ibs.policytransactions.application.PolicyIssuance;
import org.ibs.policytransactions.application.PolicyOperation;
import org.ibs.policytransactions.domain.money.Money;
import org.ibs.policytransactions.domain.policy.InsuredVehicle;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Accepts issuance requests and returns operation receipts for the
 * authenticated caller.
 */
@Profile("local")
@RestController
public class PolicyIssuanceController {

    private final PolicyIssuance issuance;

    public PolicyIssuanceController(PolicyIssuance issuance) {
        this.issuance = issuance;
    }

    @PostMapping("/policies")
    public ResponseEntity<OperationResponse> issue(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody IssueRequest request
    ) {
        if (request.vehicles() == null) {
            throw new IllegalArgumentException("vehicles are required");
        }
        List<InsuredVehicle> vehicles = request.vehicles().stream()
                .map(PolicyIssuanceController::insuredVehicle)
                .toList();
        PolicyOperation operation = issuance.issue(actor(jwt), key, request.effectiveDate(), vehicles);
        return ResponseEntity.accepted()
                .location(URI.create("/operations/" + operation.operationId()))
                .body(OperationResponse.from(operation));
    }

    @GetMapping("/operations/{id}")
    public ResponseEntity<OperationResponse> operation(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return ResponseEntity.of(issuance.findOperation(actor(jwt), id).map(OperationResponse::from));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalidRequest(IllegalArgumentException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(PolicyIssuance.IdempotencyConflict.class)
    ProblemDetail idempotencyConflict(PolicyIssuance.IdempotencyConflict exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
    }

    private static PolicyActor actor(Jwt jwt) {
        return new PolicyActor(jwt.getClaimAsString("iss"), jwt.getSubject());
    }

    private static InsuredVehicle insuredVehicle(VehicleRequest vehicle) {
        if (vehicle == null || vehicle.itemId() == null || vehicle.sumInsured() == null
                || !vehicle.sumInsured().matches("[0-9]{1,15}(\\.[0-9]{1,2})?")) {
            throw new IllegalArgumentException("Each vehicle requires an itemId and a decimal sumInsured");
        }
        return new InsuredVehicle(vehicle.itemId(), Money.of(vehicle.sumInsured()));
    }

    /** The initial coverage and effective date requested for a new policy. */
    public record IssueRequest(LocalDate effectiveDate, List<VehicleRequest> vehicles) {
    }

    /** The client item identifier and its insured amount in naira. */
    public record VehicleRequest(UUID itemId, String sumInsured) {
    }

    /** The operation receipt, with the signed NGN amount encoded as a decimal string. */
    public record OperationResponse(
            UUID operationId,
            UUID policyId,
            long candidateVersion,
            String status,
            LocalDate effectiveDate,
            Instant acceptedAt,
            String adjustment,
            String currency
    ) {
        static OperationResponse from(PolicyOperation operation) {
            return new OperationResponse(
                    operation.operationId(), operation.policyId(), operation.candidateVersion(),
                    operation.status(), operation.effectiveDate(), operation.acceptedAt(),
                    operation.adjustment().amount().toPlainString(), "NGN"
            );
        }
    }
}
