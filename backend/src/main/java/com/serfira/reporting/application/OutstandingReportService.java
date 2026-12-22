package com.serfira.reporting.application;

import com.serfira.contract.application.AgingReportSourcePort;
import com.serfira.contract.application.CohortReceivableSnapshot;
import com.serfira.contract.application.CollectionCohortSourcePort;
import com.serfira.payment.application.CollectedAllocationPort;
import com.serfira.settlement.application.SettlementCashPort;
import com.serfira.shared.clock.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Builds the outstanding report (T36, PRD R-1, ADR-026): composes the read-only ports of the modules that own
 * the data and hands their values to {@link OutstandingMetricsCalculator}. Read-only — the report writes nothing.
 *
 * <p>This service opens the transaction: read-only at {@code REPEATABLE_READ}, which every port joins. All
 * sources of one report therefore read one database snapshot and one cutoff, so its metrics reconcile with
 * each other even while payments, voids or settlements commit concurrently. A read-only transaction at this
 * level never fails with a serialization error.
 */
@Service
public class OutstandingReportService {

	private final AgingReportSourcePort owedInstallments;
	private final CollectionCohortSourcePort cohort;
	private final CollectedAllocationPort collected;
	private final SettlementCashPort settlementCash;
	private final Clock clock;

	public OutstandingReportService(AgingReportSourcePort owedInstallments, CollectionCohortSourcePort cohort,
			CollectedAllocationPort collected, SettlementCashPort settlementCash, Clock clock) {
		this.owedInstallments = owedInstallments;
		this.cohort = cohort;
		this.collected = collected;
		this.settlementCash = settlementCash;
		this.clock = clock;
	}

	/**
	 * The metrics as of {@code asOf} (today only).
	 *
	 * @param asOf requested business date; {@code null} means today. Any other value is rejected.
	 * @throws InvalidAsOfDateException if {@code asOf} is not today (400 {@code INVALID_AS_OF_DATE})
	 */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public OutstandingMetrics outstanding(LocalDate asOf) {
		return outstandingAsAt(ReportCutoff.today(asOf, clock));
	}

	/**
	 * The metrics at any cutoff, rebuilt from the recorded history. Not reachable over HTTP.
	 *
	 * @param cutoff the business date and the recording instant up to which history counts
	 */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public OutstandingMetrics outstandingAsAt(ReportCutoff cutoff) {
		LocalDate asOf = cutoff.asOf();
		OffsetDateTime before = cutoff.before();
		LocalDate periodFrom = OutstandingMetricsCalculator.periodFrom(asOf);
		List<CohortReceivableSnapshot> cohortInstallments = cohort.findCohort(periodFrom, asOf, before);
		List<UUID> cohortIds = cohortInstallments.stream().map(CohortReceivableSnapshot::installmentId).toList();
		BigDecimal collectedOnCohort = collected.sumCollected(cohortIds, before);
		BigDecimal cash = settlementCash.sumCashReceived(periodFrom, asOf, before);
		return OutstandingMetricsCalculator.calculate(asOf,
				owedInstallments.findOutstandingInstallments(asOf, before), cohortInstallments, collectedOnCohort,
				cash);
	}
}
