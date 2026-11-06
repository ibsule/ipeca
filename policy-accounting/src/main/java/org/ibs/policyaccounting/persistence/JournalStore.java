package org.ibs.policyaccounting.persistence;

import org.ibs.policyaccounting.domain.JournalLine;
import org.ibs.policyaccounting.domain.PostingReceipt;
import org.ibs.policyaccounting.domain.PostingRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Stores immutable posting receipts and journal legs. PostgreSQL checks
 * the journal at commit, after both legs have been inserted.
 */
@Repository
public class JournalStore {

    private final JdbcClient jdbc;

    public JournalStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean insertReceipt(PostingReceipt receipt) {
        PostingRequest request = receipt.request();
        PostingRequest.Correction correction = request.correction();

        return jdbc.sql("""
                INSERT INTO policy_accounting.posting_receipts (
                    operation_id, policy_id, effective_date, posted_at, adjustment,
                    corrects_operation_id, correction_reason, actor_issuer, actor_subject
                ) VALUES (
                    :id, :policy, :effective, :posted, :adjustment,
                    :original, :reason, :issuer, :subject
                )
                ON CONFLICT (operation_id) DO NOTHING
                """)
                .param("id", request.operationId())
                .param("policy", request.policyId())
                .param("effective", request.effectiveDate())
                .param("posted", receipt.postedAt().atOffset(ZoneOffset.UTC))
                .param("adjustment", request.adjustment())
                .param("original", correction == null ? null : correction.originalOperationId())
                .param("reason", correction == null ? null : correction.reason())
                .param("issuer", correction == null ? null : correction.issuer())
                .param("subject", correction == null ? null : correction.subject())
                .update() == 1;
    }

    public void insertJournal(PostingRequest request) {
        boolean charge = request.adjustment().signum() > 0;
        jdbc.sql("""
                INSERT INTO policy_accounting.journal_lines (operation_id, account, side, amount)
                VALUES (:id, 'POLICY_RECEIVABLE', :receivableSide, :amount),
                       (:id, 'PREMIUM_CONTROL', :premiumSide, :amount)
                """)
                .param("id", request.operationId())
                .param("receivableSide", charge ? "DEBIT" : "CREDIT")
                .param("premiumSide", charge ? "CREDIT" : "DEBIT")
                .param("amount", request.adjustment().abs())
                .update();
    }

    public Optional<PostingReceipt> findReceipt(UUID operationId) {
        return jdbc.sql("SELECT * FROM policy_accounting.posting_receipts WHERE operation_id = :id")
                .param("id", operationId)
                .query(JournalStore::receipt)
                .optional();
    }

    public List<PostingReceipt> findStatement(UUID policyId) {
        return jdbc.sql("""
                SELECT * FROM policy_accounting.posting_receipts
                WHERE policy_id = :policy
                ORDER BY effective_date, posted_at, operation_id
                """)
                .param("policy", policyId)
                .query(JournalStore::receipt)
                .list();
    }

    public List<JournalLine> findJournal(UUID operationId) {
        return jdbc.sql("""
                SELECT operation_id, account, side, amount
                FROM policy_accounting.journal_lines
                WHERE operation_id = :id
                ORDER BY account
                """)
                .param("id", operationId)
                .query((rs, row) -> new JournalLine(
                        rs.getObject("operation_id", UUID.class),
                        rs.getString("account"),
                        rs.getString("side"),
                        rs.getBigDecimal("amount")))
                .list();
    }

    private static PostingReceipt receipt(ResultSet rs, int row) throws SQLException {
        UUID original = rs.getObject("corrects_operation_id", UUID.class);
        PostingRequest.Correction correction = original == null ? null : new PostingRequest.Correction(
                original, rs.getString("correction_reason"),
                rs.getString("actor_issuer"), rs.getString("actor_subject"));
        return new PostingReceipt(
                new PostingRequest(
                        rs.getObject("operation_id", UUID.class),
                        rs.getObject("policy_id", UUID.class),
                        rs.getObject("effective_date", LocalDate.class),
                        rs.getBigDecimal("adjustment"),
                        correction),
                rs.getObject("posted_at", OffsetDateTime.class).toInstant()
        );
    }
}
