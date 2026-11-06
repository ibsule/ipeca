package org.ibs.policyaccounting.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** The posted adjustments and their total for one policy in NGN. */
public record AccountStatement(UUID policyId, List<PostingReceipt> entries, BigDecimal balance) {
    public AccountStatement {
        entries = List.copyOf(entries);
    }
}
