package com.serfira.payment.application;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.UUID;

/**
 * The {@code payment} module's read seam for cash collected on installments (T36, ADR-026 D5/D8): the
 * collection-rate numerator of the outstanding report. {@code payment_allocation} is {@code payment}-owned,
 * so {@code reporting} reads it only through this port.
 */
public interface CollectedAllocationPort {

	/**
	 * {@code Σ} PENALTY + INTEREST + PRINCIPAL allocation on the given installments, of the payments recorded
	 * before {@code before} and not voided before it. Cash paid early for an installment counts.
	 *
	 * <p>Excluded: EXCESS allocations (they carry no installment and become credit), the allocations of
	 * payments voided before the instant (ADR-020), and anything that is not a payment — credit applications,
	 * settlements, write-offs and penalty adjustments write no {@code payment_allocation} row.
	 *
	 * <p>It must run inside the caller's transaction, opened at {@code REPEATABLE_READ}, so that all sources of
	 * one report read one database snapshot.
	 *
	 * @param installmentIds the cohort; an empty input yields zero, and a repeated id counts once
	 * @param before         an event counts when it was recorded strictly before this instant
	 * @return scale-2 money, {@code >= 0}
	 */
	BigDecimal sumCollected(Collection<UUID> installmentIds, OffsetDateTime before);
}
