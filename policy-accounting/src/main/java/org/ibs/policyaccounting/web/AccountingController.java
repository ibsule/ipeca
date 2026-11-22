package org.ibs.policyaccounting.web;

import org.ibs.policyaccounting.application.PolicyAccounting;
import org.ibs.policyaccounting.security.PolicyAccess;
import org.ibs.policyaccounting.domain.AccountStatement;
import org.ibs.policyaccounting.domain.JournalLine;
import org.ibs.policyaccounting.domain.PostingReceipt;
import org.ibs.policyaccounting.domain.PostingRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Exposes the ledger to finance callers and records manual corrections
 * with the authenticated actor's identity.
 */
@RestController
@ConditionalOnProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri")
public class AccountingController {

    private final PolicyAccounting accounting;

    private final PolicyAccess access;

    public AccountingController(PolicyAccounting accounting, PolicyAccess access) {
        this.accounting = accounting;
        this.access = access;
    }

    @GetMapping("/policies/{policyId}/statement")
    public ResponseEntity<StatementResponse> statement(@PathVariable UUID policyId, @AuthenticationPrincipal Jwt actor) {
        access.requireRead(actor, policyId);
        AccountStatement statement = accounting.statement(policyId);
        if (statement.entries().isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(new StatementResponse(
                policyId, "NGN", statement.balance().toPlainString(),
                statement.entries().stream().map(ReceiptResponse::from).toList()
        ));
    }

    @GetMapping("/journals/{operationId}")
    public ResponseEntity<JournalResponse> journal(@PathVariable UUID operationId, @AuthenticationPrincipal Jwt actor) {
        return ResponseEntity.of(accounting.receipt(operationId).map(receipt -> {
            access.requireRead(actor, receipt.request().policyId());
            return new JournalResponse(
                    ReceiptResponse.from(receipt),
                    accounting.journal(operationId).stream().map(LineResponse::from).toList());
        }));
    }

    @PostMapping("/policies/{policyId}/corrections")
    public ResponseEntity<ReceiptResponse> correct(
            @PathVariable UUID policyId,
            @AuthenticationPrincipal Jwt actor,
            @RequestBody CorrectionRequest request
    ) {
        if (request.operationId() == null || request.originalOperationId() == null
                || request.effectiveDate() == null || request.adjustment() == null
                || !request.adjustment().matches("-?[0-9]{1,17}(\\.[0-9]{1,2})?")
                || request.reason() == null || request.reason().isBlank() || request.reason().length() > 500) {
            throw new IllegalArgumentException(
                    "A correction requires operation IDs, an effective date, a signed NGN amount, and a reason"
            );
        }

        PostingReceipt receipt = accounting.post(new PostingRequest(
                request.operationId(), policyId, request.effectiveDate(), new BigDecimal(request.adjustment()),
                new PostingRequest.Correction(
                        request.originalOperationId(), request.reason(), actor.getClaimAsString("iss"),
                        actor.getSubject())
        ));
        return ResponseEntity.created(URI.create("/journals/" + request.operationId()))
                .body(ReceiptResponse.from(receipt));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalidCorrection(IllegalArgumentException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(PolicyAccounting.PostingConflict.class)
    ProblemDetail postingConflict(PolicyAccounting.PostingConflict exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
    }

    /** A signed correction with a caller-supplied operation ID for safe retries. */
    public record CorrectionRequest(
            UUID operationId, UUID originalOperationId, LocalDate effectiveDate,
            String adjustment, String reason
    ) {
    }

    /** The policy's posted adjustments and balance in NGN. */
    public record StatementResponse(UUID policyId, String currency, String balance, List<ReceiptResponse> entries) {
    }

    /** The receipt and any debit and credit legs recorded against it. */
    public record JournalResponse(ReceiptResponse receipt, List<LineResponse> lines) {
    }

    /** A durable posting result with a decimal-string amount and optional correction details. */
    public record ReceiptResponse(
            UUID operationId, UUID policyId, LocalDate effectiveDate, Instant postedAt,
            String currency, String adjustment, PostingRequest.Correction correction
    ) {
        static ReceiptResponse from(PostingReceipt receipt) {
            PostingRequest request = receipt.request();
            return new ReceiptResponse(
                    request.operationId(), request.policyId(), request.effectiveDate(), receipt.postedAt(),
                    "NGN", request.adjustment().toPlainString(), request.correction());
        }
    }

    /** A debit or credit leg, expressed as a positive decimal amount. */
    public record LineResponse(String account, String side, String amount) {
        static LineResponse from(JournalLine line) {
            return new LineResponse(line.account(), line.side(), line.amount().toPlainString());
        }
    }
}
