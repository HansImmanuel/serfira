package com.serfira.contract.application;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * The {@code contract} module's read seam for the aging report (T8, PRD D-2, ADR-013 A-7): every owed
 * installment of every contract that was ACTIVE at an instant, each already carrying its days-past-due and its
 * outstanding. The {@code reporting} module buckets these rows; it never touches contract entities,
 * repositories or tables (02_TECH_SPEC.md §1 module dependency rules).
 *
 * <p>Why a port rather than {@code reporting} reading installments directly: the DPD calendar
 * ({@link com.serfira.contract.domain.InstallmentAging}) and the outstanding formula
 * ({@link com.serfira.contract.domain.InstallmentBalance}) are domain rules owned here. Exposing them once,
 * as snapshots, keeps a single definition of "late" and "outstanding" across billing, aging and reporting
 * (the T8 scope note: do not introduce a second formula).
 */
public interface AgingReportSourcePort {

	/**
	 * Snapshots of every installment with {@code outstanding > 0}, on the contracts that were ACTIVE at
	 * {@code before}, rebuilt from what had been recorded before it. A contract closed or terminated since then
	 * is included; one activated since then is not.
	 *
	 * <p>{@code SETTLED}/{@code WRITTEN_OFF}/{@code PAID} installments fall out naturally because their
	 * outstanding is zero. The order is deterministic (by contract number, then period) so paging in the caller
	 * is stable.
	 *
	 * <p>It must run inside the caller's transaction, opened at {@code REPEATABLE_READ}, so that all sources of
	 * one report read one database snapshot.
	 *
	 * @param asOf   business date to evaluate days-past-due against
	 * @param before an event counts when it was recorded strictly before this instant
	 * @return owed installment snapshots, never {@code null}; empty when nothing is outstanding
	 */
	List<InstallmentAgingSnapshot> findOutstandingInstallments(LocalDate asOf, OffsetDateTime before);
}
