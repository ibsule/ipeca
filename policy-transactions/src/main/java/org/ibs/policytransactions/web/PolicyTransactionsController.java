package org.ibs.policytransactions.web;

import org.ibs.policytransactions.application.PolicyActor;
import org.ibs.policytransactions.application.PolicyChange;
import org.ibs.policytransactions.application.PolicyHistory;
import org.ibs.policytransactions.application.PolicyTransactions;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Accepts policy transactions and exposes the authenticated caller’s history
 * and operation receipts.
 */
@Profile({"local", "demo"})
@RestController
public class PolicyTransactionsController {

    private final PolicyTransactions transactions;

    public PolicyTransactionsController(PolicyTransactions transactions) {
        this.transactions = transactions;
    }

    /** Returns the caller's policy receipts so a browser can resume pending work after reload. */
    @GetMapping("/policies")
    public List<OperationResponse> policies(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "25") int limit,
            @RequestParam(defaultValue = "0") int offset
    ) {
        return transactions.listPolicies(actor(jwt), limit, offset).stream()
                .map(OperationResponse::from).toList();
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
                .map(PolicyTransactionsController::insuredVehicle)
                .toList();
        PolicyOperation operation = transactions.issue(actor(jwt), key, request.effectiveDate(), vehicles);
        return accepted(operation);
    }

    @PostMapping("/policies/{id}/endorsements")
    public ResponseEntity<OperationResponse> endorse(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody EndorsementRequest request
    ) {
        if (request.type() == PolicyChange.Type.CANCEL) {
            throw new IllegalArgumentException("Submit cancellation to the cancellations endpoint");
        }
        PolicyChange change = new PolicyChange(
                request.type(), request.expectedVersion(), request.effectiveDate(), request.itemId(),
                request.sumInsured() == null ? null : sumInsured(request.sumInsured())
        );
        return accepted(transactions.change(actor(jwt), key, id, change));
    }

    @PostMapping("/policies/{id}/cancellations")
    public ResponseEntity<OperationResponse> cancel(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody CancellationRequest request
    ) {
        PolicyChange change = new PolicyChange(
                PolicyChange.Type.CANCEL, request.expectedVersion(), request.effectiveDate(), null, null
        );
        return accepted(transactions.change(actor(jwt), key, id, change));
    }

    @GetMapping("/policies/{id}")
    public HistoryResponse policy(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        PolicyHistory history = transactions.history(actor(jwt), id);
        return new HistoryResponse(
                history.policyId(), history.authoritativeVersion(), history.pending(),
                history.versions().stream()
                        .map(version -> new VersionResponse(
                                version.snapshot().version(), version.operationType(), version.effectiveDate(),
                                version.snapshot().period().startInclusive(),
                                version.snapshot().period().endExclusive(),
                                version.snapshot().vehicles().stream()
                                        .map(vehicle -> new VehicleRequest(
                                                vehicle.itemId(), vehicle.sumInsured().amount().toPlainString()))
                                        .toList()))
                        .toList()
        );
    }

    private static ResponseEntity<OperationResponse> accepted(PolicyOperation operation) {
        return ResponseEntity.accepted()
                .location(URI.create("/operations/" + operation.operationId()))
                .body(OperationResponse.from(operation));
    }

    @GetMapping("/operations/{id}")
    public ResponseEntity<OperationResponse> operation(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return ResponseEntity.of(transactions.findOperation(actor(jwt), id).map(OperationResponse::from));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalidRequest(IllegalArgumentException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler({PolicyTransactions.IdempotencyConflict.class, PolicyTransactions.ChangeConflict.class})
    ProblemDetail conflict(RuntimeException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(PolicyTransactions.PolicyNotFound.class)
    ProblemDetail policyNotFound(PolicyTransactions.PolicyNotFound exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    private static PolicyActor actor(Jwt jwt) {
        return new PolicyActor(jwt.getClaimAsString("iss"), jwt.getSubject());
    }

    private static InsuredVehicle insuredVehicle(VehicleRequest vehicle) {
        if (vehicle == null || vehicle.itemId() == null) {
            throw new IllegalArgumentException("Each vehicle requires an itemId");
        }
        return new InsuredVehicle(vehicle.itemId(), sumInsured(vehicle.sumInsured()));
    }

    private static Money sumInsured(String amount) {
        if (amount == null || !amount.matches("[0-9]{1,15}(\\.[0-9]{1,2})?")) {
            throw new IllegalArgumentException("sumInsured must be a positive decimal amount");
        }
        return Money.of(amount);
    }

    /** A change to vehicle coverage based on an expected policy version. */
    public record EndorsementRequest(
            PolicyChange.Type type, long expectedVersion, LocalDate effectiveDate, UUID itemId, String sumInsured
    ) {
    }

    /** The effective date and policy version for a cancellation request. */
    public record CancellationRequest(long expectedVersion, LocalDate effectiveDate) {
    }

    /** The authoritative policy history and pending status visible to the caller. */
    public record HistoryResponse(
            UUID policyId, Long authoritativeVersion, boolean pending, List<VersionResponse> versions
    ) {
    }

    /** The coverage and effective transaction associated with a finalized version. */
    public record VersionResponse(
            long version, String operationType, LocalDate effectiveDate,
            LocalDate termStart, LocalDate originalExpiry, List<VehicleRequest> vehicles
    ) {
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
