package com.serfira.contract.application;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * Early settlements executed before an instant, owned here and implemented by the settlement module, which
 * owns the settlement rows. Settlements and their allocations are append-only and filtered on
 * {@code executed_at}, the moment of execution, so the answer for a past instant never changes.
 *
 * <p>Must run inside the caller's transaction, so that it reads the same database snapshot as the caller's
 * other sources.
 */
public interface SettlementHistoryPort {

	/**
	 * Σ {@code settlement_allocation.amount} per installment over settlements executed before {@code before},
	 * scale 2. It equals {@code installment.settled_amount}, because the settlement sets that column from the
	 * same resolution lines it stores as allocations.
	 */
	Map<UUID, BigDecimal> settledByInstallment(OffsetDateTime before);
}
