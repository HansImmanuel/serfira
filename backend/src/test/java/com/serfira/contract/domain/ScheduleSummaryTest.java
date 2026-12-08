package com.serfira.contract.domain;

import com.serfira.contract.domain.ScheduleSummary.Line;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link ScheduleSummary}: the contract detail's schedule figures, computed from the schedule
 * rows with the aging report's rules (days past due after the grace period, outstanding per installment).
 */
class ScheduleSummaryTest {

	private static final int GRACE = 3;

	private static final LocalDate DUE_1 = LocalDate.of(2026, 2, 28);
	private static final LocalDate DUE_2 = LocalDate.of(2026, 3, 31);
	private static final LocalDate DUE_3 = LocalDate.of(2026, 4, 30);

	@Test
	void nothingDueYetHasNoOverdueAndTheFirstDueDateIsNext() {
		ScheduleSummary summary = ScheduleSummary.of(List.of(
				line(DUE_1, InstallmentStatus.PENDING, "1333333.33"),
				line(DUE_2, InstallmentStatus.PENDING, "1333333.33"),
				line(DUE_3, InstallmentStatus.PENDING, "1333333.34")), GRACE, LocalDate.of(2026, 1, 31));

		assertThat(summary.totalInstallmentCount()).isEqualTo(3);
		assertThat(summary.paidInstallmentCount()).isZero();
		assertThat(summary.overdueInstallmentCount()).isZero();
		assertThat(summary.nextDueDate()).isEqualTo(DUE_1);
		assertThat(summary.arrearsAmount()).isEqualTo(new BigDecimal("0.00"));
	}

	@Test
	void anInstallmentPastItsGracePeriodIsOverdueAndItsOutstandingIsTheArrears() {
		// DUE_1 + 3 days grace = 3 March; 4 March is the first overdue day (DPD 1).
		ScheduleSummary summary = ScheduleSummary.of(List.of(
				line(DUE_1, InstallmentStatus.OVERDUE, "1583333.33"),
				line(DUE_2, InstallmentStatus.PENDING, "1333333.33"),
				line(DUE_3, InstallmentStatus.PENDING, "1333333.34")), GRACE, LocalDate.of(2026, 3, 4));

		assertThat(summary.overdueInstallmentCount()).isEqualTo(1);
		assertThat(summary.arrearsAmount()).isEqualTo(new BigDecimal("1583333.33"));
		assertThat(summary.nextDueDate()).isEqualTo(DUE_2);
	}

	@Test
	void anInstallmentInsideItsGracePeriodIsNotOverdueAndIsStillTheNextDue() {
		// On the last grace day (DPD 0) the installment is due but not late: it is what the customer pays next.
		ScheduleSummary summary = ScheduleSummary.of(List.of(
				line(DUE_1, InstallmentStatus.PENDING, "1573333.33"),
				line(DUE_2, InstallmentStatus.PENDING, "1333333.33")), GRACE, LocalDate.of(2026, 3, 3));

		assertThat(summary.overdueInstallmentCount()).isZero();
		assertThat(summary.arrearsAmount()).isEqualTo(new BigDecimal("0.00"));
		assertThat(summary.nextDueDate()).isEqualTo(DUE_1);
	}

	@Test
	void arrearsSumOnlyTheOutstandingOfOverdueInstallments() {
		ScheduleSummary summary = ScheduleSummary.of(List.of(
				line(DUE_1, InstallmentStatus.PARTIALLY_PAID, "73333.33"),
				line(DUE_2, InstallmentStatus.OVERDUE, "1590000.00"),
				line(DUE_3, InstallmentStatus.PENDING, "1573333.34")), GRACE, LocalDate.of(2026, 5, 10));

		assertThat(summary.overdueInstallmentCount()).isEqualTo(3);
		assertThat(summary.arrearsAmount()).isEqualTo(new BigDecimal("3236666.67"));
		assertThat(summary.nextDueDate()).isNull();
	}

	@Test
	void aPaidInstallmentIsCountedAsPaidAndNeverAsOverdueOrNext() {
		ScheduleSummary summary = ScheduleSummary.of(List.of(
				line(DUE_1, InstallmentStatus.PAID, "0.00"),
				line(DUE_2, InstallmentStatus.PAID, "0.00"),
				line(DUE_3, InstallmentStatus.PENDING, "1333333.34")), GRACE, LocalDate.of(2026, 4, 10));

		assertThat(summary.paidInstallmentCount()).isEqualTo(2);
		assertThat(summary.overdueInstallmentCount()).isZero();
		assertThat(summary.nextDueDate()).isEqualTo(DUE_3);
	}

	@Test
	void aFullyPaidScheduleHasNoNextDueDateAndZeroArrears() {
		ScheduleSummary summary = ScheduleSummary.of(List.of(
				line(DUE_1, InstallmentStatus.PAID, "0.00"),
				line(DUE_2, InstallmentStatus.PAID, "0.00"),
				line(DUE_3, InstallmentStatus.PAID, "0.00")), GRACE, LocalDate.of(2026, 12, 8));

		assertThat(summary.totalInstallmentCount()).isEqualTo(3);
		assertThat(summary.paidInstallmentCount()).isEqualTo(3);
		assertThat(summary.overdueInstallmentCount()).isZero();
		assertThat(summary.nextDueDate()).isNull();
		assertThat(summary.arrearsAmount()).isEqualTo(new BigDecimal("0.00"));
	}

	@Test
	void settledAndWrittenOffInstallmentsAreNeitherPaidNorOwing() {
		// Paid means cash was received; settlement and write-off resolve an installment without it.
		ScheduleSummary summary = ScheduleSummary.of(List.of(
				line(DUE_1, InstallmentStatus.PAID, "0.00"),
				line(DUE_2, InstallmentStatus.SETTLED, "0.00"),
				line(DUE_3, InstallmentStatus.WRITTEN_OFF, "0.00")), GRACE, LocalDate.of(2026, 12, 8));

		assertThat(summary.paidInstallmentCount()).isEqualTo(1);
		assertThat(summary.overdueInstallmentCount()).isZero();
		assertThat(summary.nextDueDate()).isNull();
		assertThat(summary.arrearsAmount()).isEqualTo(new BigDecimal("0.00"));
	}

	@Test
	void aPastDueInstallmentThatOwesNothingIsNotOverdueWhateverItsStatus() {
		// The caller passes the outstanding net of penalty adjustments, as the aging report does: lateness is
		// decided by what is still owed, not by the stored status, so a waived remainder never counts.
		ScheduleSummary summary = ScheduleSummary.of(List.of(
				line(DUE_1, InstallmentStatus.OVERDUE, "0.00"),
				line(DUE_2, InstallmentStatus.PENDING, "1333333.33")), GRACE, LocalDate.of(2026, 3, 20));

		assertThat(summary.overdueInstallmentCount()).isZero();
		assertThat(summary.nextDueDate()).isEqualTo(DUE_2);
	}

	@Test
	void theNextDueDateIsTheEarliestOwingOneEvenWhenRowsAreUnordered() {
		ScheduleSummary summary = ScheduleSummary.of(List.of(
				line(DUE_3, InstallmentStatus.PENDING, "1333333.34"),
				line(DUE_2, InstallmentStatus.PENDING, "1333333.33")), GRACE, LocalDate.of(2026, 3, 1));

		assertThat(summary.nextDueDate()).isEqualTo(DUE_2);
	}

	@Test
	void anEmptyScheduleHasZeroCountsAndNoNextDueDate() {
		ScheduleSummary summary = ScheduleSummary.of(List.of(), GRACE, LocalDate.of(2026, 3, 1));

		assertThat(summary.totalInstallmentCount()).isZero();
		assertThat(summary.paidInstallmentCount()).isZero();
		assertThat(summary.overdueInstallmentCount()).isZero();
		assertThat(summary.nextDueDate()).isNull();
		assertThat(summary.arrearsAmount()).isEqualTo(new BigDecimal("0.00"));
	}

	@Test
	void negativeGraceIsRejected() {
		assertThatThrownBy(() -> ScheduleSummary.of(List.of(), -1, LocalDate.of(2026, 3, 1)))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("gracePeriodDays");
	}

	private static Line line(LocalDate dueDate, InstallmentStatus status, String outstanding) {
		return new Line(dueDate, status, new BigDecimal(outstanding));
	}
}
