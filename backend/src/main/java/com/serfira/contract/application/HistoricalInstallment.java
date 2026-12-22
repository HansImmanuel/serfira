package com.serfira.contract.application;

import com.serfira.contract.domain.InstallmentBalance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * One installment's receivable components as recorded before an instant. The balance is computed by
 * {@link InstallmentBalance}, the formula the live installment row uses, so at the current instant it equals
 * the live balance.
 *
 * @param principal          scheduled principal
 * @param recognizedInterest interest billed before the instant
 * @param grossPenalty       penalty accrued before the instant
 * @param penaltyAdjustment  waive and reduce recorded before the instant
 * @param paidByCash         resolved by payments recorded before the instant and not voided before it
 * @param paidByCredit       resolved by customer credit applied before the instant
 * @param settled            resolved by a settlement executed before the instant
 * @param writtenOff         resolved by a write-off recorded before the instant
 */
public record HistoricalInstallment(UUID installmentId, int periodNo, LocalDate dueDate, BigDecimal principal,
		BigDecimal recognizedInterest, BigDecimal grossPenalty, BigDecimal penaltyAdjustment, BigDecimal paidByCash,
		BigDecimal paidByCredit, BigDecimal settled, BigDecimal writtenOff) {

	public HistoricalInstallment {
		Objects.requireNonNull(installmentId, "installmentId");
		Objects.requireNonNull(dueDate, "dueDate");
		Objects.requireNonNull(principal, "principal");
		Objects.requireNonNull(recognizedInterest, "recognizedInterest");
		Objects.requireNonNull(grossPenalty, "grossPenalty");
		Objects.requireNonNull(penaltyAdjustment, "penaltyAdjustment");
		Objects.requireNonNull(paidByCash, "paidByCash");
		Objects.requireNonNull(paidByCredit, "paidByCredit");
		Objects.requireNonNull(settled, "settled");
		Objects.requireNonNull(writtenOff, "writtenOff");
	}

	/** Everything that resolved the installment as a payment: cash plus customer credit. */
	public BigDecimal paid() {
		return paidByCash.add(paidByCredit);
	}

	public InstallmentBalance balance() {
		return InstallmentBalance.of(principal, recognizedInterest, grossPenalty, penaltyAdjustment, paid(), settled,
				writtenOff);
	}
}
