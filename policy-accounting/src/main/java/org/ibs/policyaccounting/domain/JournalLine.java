package org.ibs.policyaccounting.domain;

import java.math.BigDecimal;
import java.util.UUID;

/** A debit or credit leg belonging to the journal identified by operation ID. */
public record JournalLine(UUID operationId, String account, String side, BigDecimal amount) {
}
