package org.ibs.policyaccounting;

import org.ibs.policyaccounting.application.PolicyAccounting;
import org.ibs.policyaccounting.domain.AccountStatement;
import org.ibs.policyaccounting.domain.JournalLine;
import org.ibs.policyaccounting.domain.PostingReceipt;
import org.ibs.policyaccounting.domain.PostingRequest;
import org.ibs.policyaccounting.persistence.JournalStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("local")
class PolicyAccountingIntegrationTest {

    @Autowired
    private PolicyAccounting accounting;

    @Autowired
    private JournalStore store;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void reconcilesThePolicyLifecycleAndKeepsCorrectionsSeparate() {
        UUID policy = UUID.randomUUID();
        PostingRequest issuance = premium(policy, "2027-01-01", "365000.00");
        PostingRequest endorsement = premium(policy, "2027-04-11", "132500.00");
        PostingRequest cancellation = premium(policy, "2027-07-20", "-247500.00");
        accounting.post(issuance);
        accounting.post(endorsement);
        accounting.post(cancellation);

        assertEquals(new BigDecimal("250000.00"), accounting.statement(policy).balance());
        assertEquals(List.of(
                new JournalLine(issuance.operationId(), "POLICY_RECEIVABLE", "DEBIT", new BigDecimal("365000.00")),
                new JournalLine(issuance.operationId(), "PREMIUM_CONTROL", "CREDIT", new BigDecimal("365000.00"))
        ), accounting.journal(issuance.operationId()));
        assertEquals(List.of(
                new JournalLine(cancellation.operationId(), "POLICY_RECEIVABLE", "CREDIT", new BigDecimal("247500.00")),
                new JournalLine(cancellation.operationId(), "PREMIUM_CONTROL", "DEBIT", new BigDecimal("247500.00"))
        ), accounting.journal(cancellation.operationId()));

        PostingRequest correction = new PostingRequest(
                UUID.randomUUID(), policy, LocalDate.parse("2027-07-21"), new BigDecimal("-1000.00"),
                new PostingRequest.Correction(issuance.operationId(), "Corrected the original charge",
                        "https://issuer.ipeca.test", "finance-user")
        );
        PostingReceipt corrected = accounting.post(correction);
        assertEquals(corrected, accounting.post(correction));

        AccountStatement statement = accounting.statement(policy);
        assertEquals(new BigDecimal("249000.00"), statement.balance());
        assertEquals(List.of(issuance, endorsement, cancellation, correction),
                statement.entries().stream().map(PostingReceipt::request).toList());
    }

    @Test
    void concurrentRetriesProduceOneReceiptAndOneJournal() throws Exception {
        UUID policy = UUID.randomUUID();
        PostingRequest request = premium(policy, "2027-01-01", "1000.00");

        CompletableFuture<PostingReceipt> first = CompletableFuture.supplyAsync(() -> accounting.post(request));
        CompletableFuture<PostingReceipt> retry = CompletableFuture.supplyAsync(() -> accounting.post(request));

        assertEquals(first.get(10, TimeUnit.SECONDS), retry.get(10, TimeUnit.SECONDS));
        assertEquals(1, accounting.statement(policy).entries().size());
        assertEquals(2, accounting.journal(request.operationId()).size());

        PostingRequest different = PostingRequest.premium(
                request.operationId(), policy, request.effectiveDate(), new BigDecimal("1100.00")
        );
        assertThrows(PolicyAccounting.PostingConflict.class, () -> accounting.post(different));
    }

    @Test
    void zeroAdjustmentHasADurableReceiptWithoutJournalLines() {
        UUID policy = UUID.randomUUID();
        PostingRequest zero = premium(policy, "2027-04-11", "0.00");

        PostingReceipt receipt = accounting.post(zero);

        assertEquals(receipt, accounting.post(zero));
        assertEquals(List.of(receipt), accounting.statement(policy).entries());
        assertEquals(new BigDecimal("0.00"), accounting.statement(policy).balance());
        assertTrue(accounting.journal(zero.operationId()).isEmpty());
    }

    @Test
    void databaseRejectsAnIncompleteJournalAndRollsBackItsReceipt() {
        PostingRequest request = premium(UUID.randomUUID(), "2027-01-01", "1000.00");
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> transaction.executeWithoutResult(status -> {
            assertTrue(store.insertReceipt(new PostingReceipt(request, Instant.now())));
            jdbc.sql("""
                    INSERT INTO policy_accounting.journal_lines (operation_id, account, side, amount)
                    VALUES (:id, 'POLICY_RECEIVABLE', 'DEBIT', 1000.00)
                    """).param("id", request.operationId()).update();
        }));

        SQLException databaseFailure = assertInstanceOf(
                SQLException.class, NestedExceptionUtils.getMostSpecificCause(failure));
        assertEquals("23514", databaseFailure.getSQLState());
        assertTrue(store.findReceipt(request.operationId()).isEmpty());
        assertTrue(accounting.journal(request.operationId()).isEmpty());
        assertFalse(jdbc.sql("""
                SELECT has_table_privilege(current_user, 'policy_accounting.posting_receipts', 'UPDATE,DELETE')
                """).query(Boolean.class).single());
    }

    @Test
    void correctionCannotReferenceAnotherPolicy() {
        PostingRequest original = premium(UUID.randomUUID(), "2027-01-01", "1000.00");
        accounting.post(original);
        PostingRequest correction = new PostingRequest(
                UUID.randomUUID(), UUID.randomUUID(), original.effectiveDate(), new BigDecimal("-100.00"),
                new PostingRequest.Correction(original.operationId(), "Wrong policy",
                        "https://issuer.ipeca.test", "finance-user")
        );

        assertThrows(IllegalArgumentException.class, () -> accounting.post(correction));
        assertTrue(store.findReceipt(correction.operationId()).isEmpty());
    }

    private static PostingRequest premium(UUID policy, String date, String amount) {
        return PostingRequest.premium(UUID.randomUUID(), policy, LocalDate.parse(date), new BigDecimal(amount));
    }
}
