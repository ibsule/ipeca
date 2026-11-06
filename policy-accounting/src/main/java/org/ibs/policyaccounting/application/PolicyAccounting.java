package org.ibs.policyaccounting.application;

import org.ibs.policyaccounting.domain.AccountStatement;
import org.ibs.policyaccounting.domain.JournalLine;
import org.ibs.policyaccounting.domain.PostingReceipt;
import org.ibs.policyaccounting.domain.PostingRequest;
import org.ibs.policyaccounting.persistence.JournalStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Posts premium and correction requests and reads the resulting ledger.
 * Operation identity is checked before a journal can be written twice.
 */
@Service
public class PolicyAccounting {

    private final JournalStore store;

    public PolicyAccounting(JournalStore store) {
        this.store = store;
    }

    /**
     * Commits the receipt and balanced journal together. Identical retries
     * return the original receipt, including its posting time.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PostingReceipt post(PostingRequest request) {
        if (request.correction() != null) {
            validateCorrection(request);
        }

        PostingReceipt receipt = new PostingReceipt(
                request, Instant.now().truncatedTo(ChronoUnit.MICROS));
        if (!store.insertReceipt(receipt)) {
            PostingReceipt previous = store.findReceipt(request.operationId()).orElseThrow();
            if (!previous.request().equals(request)) {
                throw new PostingConflict();
            }
            return previous;
        }

        if (request.adjustment().signum() != 0) {
            store.insertJournal(request);
        }
        return receipt;
    }

    public AccountStatement statement(UUID policyId) {
        List<PostingReceipt> entries = store.findStatement(policyId);
        BigDecimal balance = entries.stream()
                .map(entry -> entry.request().adjustment())
                .reduce(new BigDecimal("0.00"), BigDecimal::add);
        return new AccountStatement(policyId, entries, balance);
    }

    /** Finds the receipt even when a zero adjustment has no journal lines. */
    public Optional<PostingReceipt> receipt(UUID operationId) {
        return store.findReceipt(operationId);
    }

    public List<JournalLine> journal(UUID operationId) {
        return store.findJournal(operationId);
    }

    private void validateCorrection(PostingRequest request) {
        PostingRequest original = store.findReceipt(request.correction().originalOperationId())
                .map(PostingReceipt::request)
                .filter(posting -> posting.policyId().equals(request.policyId()))
                .filter(posting -> posting.correction() == null && posting.adjustment().signum() != 0)
                .orElseThrow(() -> new IllegalArgumentException(
                        "A correction must reference a nonzero premium posting for the same policy"));

        if (request.effectiveDate().isBefore(original.effectiveDate())) {
            throw new IllegalArgumentException("A correction cannot take effect before the original posting");
        }
    }

    /** Indicates that an operation ID already belongs to a different posting. */
    public static final class PostingConflict extends RuntimeException {
        public PostingConflict() {
            super("Operation ID already belongs to a different posting");
        }
    }
}
