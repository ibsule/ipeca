package org.ibs.policyaccounting.domain;

import java.time.Instant;

/**
 * The durable result of accepting an Accounting operation. A zero adjustment
 * has a receipt and contributes no journal lines.
 */
public record PostingReceipt(PostingRequest request, Instant postedAt) {
}
