package com.serfira.contract.application;

import java.util.List;

/**
 * What the outstanding report reads from the {@code contract} module. Both lists are in contract-number, then
 * period order.
 *
 * @param owed   every installment with {@code outstanding > 0} of the contracts ACTIVE at the cutoff, the same
 *               rows as {@link AgingReportSourcePort#findOutstandingInstallments}
 * @param cohort every installment due in the collection period on a contract activated before the cutoff,
 *               whatever its status then (ACTIVE, CLOSED or TERMINATED), so a contract that matured, settled or
 *               was written off during the period still counts. Installments with nothing recognized are included
 *               with zero.
 */
public record OutstandingReportSource(List<InstallmentAgingSnapshot> owed, List<CohortReceivableSnapshot> cohort) {

	public OutstandingReportSource {
		owed = List.copyOf(owed);
		cohort = List.copyOf(cohort);
	}
}
