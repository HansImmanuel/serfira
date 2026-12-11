package com.serfira.contract.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * The schedule figures shown at the top of a contract's detail: how many installments there are, how many are
 * paid, how many are overdue, when the next one falls due and how much is in arrears.
 *
 * <p>They are computed on the server so the client never aggregates schedule rows, and they use the same rules
 * as the aging report:
 * <ul>
 *   <li>An installment <b>owes</b> money while its outstanding ({@link InstallmentBalance}, net of active
 *       penalty adjustments) is above zero. Lateness is decided by what is owed, not by the stored status.</li>
 *   <li>An owing installment is <b>overdue</b> when its days past due ({@link InstallmentAging}, counted after
 *       the grace period) is at least 1 on the business date. Inside the grace period it is due but not yet
 *       late, exactly like the aging report's {@code current} bucket.</li>
 *   <li><b>Arrears</b> is the sum of the outstanding of the overdue installments, so it equals the contract's
 *       aging buckets other than {@code current}.</li>
 *   <li>The <b>next due date</b> is the earliest due date among owing installments that are not overdue,
 *       including one still inside its grace period: the payment the customer should make next. Overdue
 *       installments are reported by the overdue count and the arrears instead. {@code null} when nothing
 *       owing remains in that set, for example on a fully paid schedule.</li>
 *   <li><b>Paid</b> counts installments with status {@link InstallmentStatus#PAID}, which means cash was
 *       received. A settled or written-off installment is resolved without being paid, so it is not counted.</li>
 * </ul>
 *
 * @param totalInstallmentCount   number of installments in the schedule
 * @param paidInstallmentCount    installments with status {@code PAID}
 * @param overdueInstallmentCount owing installments with days past due {@code >= 1}
 * @param nextDueDate             earliest due date of an owing installment that is not overdue, or {@code null}
 * @param arrearsAmount           sum of the outstanding of the overdue installments, scale-2, {@code >= 0}
 */
public record ScheduleSummary(int totalInstallmentCount, int paidInstallmentCount, int overdueInstallmentCount,
		LocalDate nextDueDate, BigDecimal arrearsAmount) {

	/**
	 * One schedule row as the summary reads it.
	 *
	 * @param dueDate     the installment's due date
	 * @param status      the installment's stored status
	 * @param outstanding the installment's outstanding, net of active penalty adjustments, scale-2
	 */
	public record Line(LocalDate dueDate, InstallmentStatus status, BigDecimal outstanding) {

		public Line {
			Objects.requireNonNull(dueDate, "dueDate");
			Objects.requireNonNull(status, "status");
			Objects.requireNonNull(outstanding, "outstanding");
		}
	}

	/**
	 * Summarises a schedule on a business date.
	 *
	 * @param lines           every installment of the contract, in any order
	 * @param gracePeriodDays the contract's grace period, {@code >= 0}
	 * @param asOf            the business date the figures are for
	 */
	public static ScheduleSummary of(List<Line> lines, int gracePeriodDays, LocalDate asOf) {
		Objects.requireNonNull(lines, "lines");
		Objects.requireNonNull(asOf, "asOf");
		if (gracePeriodDays < 0) {
			throw new IllegalArgumentException("gracePeriodDays must be >= 0 but was " + gracePeriodDays);
		}
		int paid = 0;
		int overdue = 0;
		LocalDate nextDueDate = null;
		BigDecimal arrears = BigDecimal.ZERO.setScale(2);
		for (Line line : lines) {
			if (line.status() == InstallmentStatus.PAID) {
				paid++;
			}
			if (line.outstanding().signum() <= 0) {
				continue;
			}
			if (InstallmentAging.daysPastDue(line.dueDate(), gracePeriodDays, asOf) >= 1) {
				overdue++;
				arrears = arrears.add(line.outstanding());
			} else if (nextDueDate == null || line.dueDate().isBefore(nextDueDate)) {
				nextDueDate = line.dueDate();
			}
		}
		return new ScheduleSummary(lines.size(), paid, overdue, nextDueDate, arrears);
	}
}
