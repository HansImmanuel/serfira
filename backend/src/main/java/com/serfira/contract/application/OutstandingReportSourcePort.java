package com.serfira.contract.application;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * The {@code contract} module's read seam for the outstanding report. The {@code reporting} module never reads
 * {@code installment} rows itself; it asks this port for the owed installments and for the collection-rate
 * cohort, and asks the {@code payment} module for what was collected on that cohort.
 *
 * <p>Both lists come from one call because both are views of the same rebuilt history. Rebuilding it aggregates
 * every recorded event of every contract, so a report must do it once.
 */
public interface OutstandingReportSourcePort {

	/**
	 * The receivables of the report on {@code asOf}, rebuilt from what had been recorded before {@code before}.
	 *
	 * <p>It must run inside the caller's transaction, opened at {@code REPEATABLE_READ}, so that all sources of
	 * one report read one database snapshot.
	 *
	 * @param asOf       business date to evaluate days-past-due against, and the last due date of the cohort
	 * @param cohortFrom first due date of the cohort, inclusive; not after {@code asOf}
	 * @param before     an event counts when it was recorded strictly before this instant
	 */
	OutstandingReportSource readOutstandingReport(LocalDate asOf, LocalDate cohortFrom, OffsetDateTime before);
}
