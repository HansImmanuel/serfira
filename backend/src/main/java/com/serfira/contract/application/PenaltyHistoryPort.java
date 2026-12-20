package com.serfira.contract.application;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Penalty recorded per installment before an instant, owned here and implemented by the penalty module, which
 * owns the accrual and adjustment rows. Both tables are append-only, and both are filtered on
 * {@code created_at}, the moment a row was recorded, so the answer for a past instant never changes.
 *
 * <p>Must run inside the caller's transaction, so that it reads the same database snapshot as the caller's
 * other sources.
 */
public interface PenaltyHistoryPort {

	/** Penalty per installment recorded before {@code before}; installments with neither row are absent. */
	Map<UUID, PenaltyHistory> penaltyByInstallment(OffsetDateTime before);

	/**
	 * @param grossAccrued Σ {@code penalty_accrual.amount}, scale 2, {@code >= 0}
	 * @param adjustment   Σ {@code penalty_adjustment.amount} (waive and reduce), scale 2, {@code >= 0}
	 */
	record PenaltyHistory(BigDecimal grossAccrued, BigDecimal adjustment) {

		public PenaltyHistory {
			Objects.requireNonNull(grossAccrued, "grossAccrued");
			Objects.requireNonNull(adjustment, "adjustment");
		}
	}
}
