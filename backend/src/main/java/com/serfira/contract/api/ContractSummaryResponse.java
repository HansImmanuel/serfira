package com.serfira.contract.api;

import com.serfira.contract.domain.ScheduleSummary;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Schedule figures of one contract on the business date, computed on the server from the schedule rows with
 * the aging report's rules (see {@link ScheduleSummary} for each definition). The client shows them as given
 * and never derives them from the rows.
 *
 * @param totalInstallmentCount   number of installments in the schedule
 * @param paidInstallmentCount    installments with status {@code PAID}
 * @param overdueInstallmentCount installments that still owe money and are past their grace period
 * @param nextDueDate             earliest due date of an installment that still owes money and is not overdue;
 *                                {@code null} when there is none, e.g. on a fully paid contract
 * @param arrearsAmount           outstanding of the overdue installments, an exact decimal string on the wire;
 *                                {@code "0.00"} when nothing is overdue
 */
public record ContractSummaryResponse(
		int totalInstallmentCount,
		int paidInstallmentCount,
		int overdueInstallmentCount,
		LocalDate nextDueDate,
		BigDecimal arrearsAmount) {

	public static ContractSummaryResponse from(ScheduleSummary summary) {
		return new ContractSummaryResponse(summary.totalInstallmentCount(), summary.paidInstallmentCount(),
				summary.overdueInstallmentCount(), summary.nextDueDate(), summary.arrearsAmount());
	}
}
