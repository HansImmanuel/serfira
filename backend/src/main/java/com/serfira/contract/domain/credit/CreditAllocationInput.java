package com.serfira.contract.domain.credit;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * The receivable of one installment as the credit-apply engine needs to see it, built entirely from
 * {@code contract}-owned columns (03_DOMAIN_MODEL.md §1.4; task T14).
 *
 * <p><b>Why the per-component split is reconstructed, not read.</b> A payment records its component split
 * in {@code payment_allocation}, which {@code contract} must not read (02_TECH_SPEC.md §1), and a credit
 * application never writes {@code payment_allocation} at all (the per-component caps police credit through their
 * own trigger on {@code contract_credit_application}, V28, only at COMMIT). The only resolution figure {@code contract} owns is the lumped
 * {@code resolvedAmount = paid + settled + written_off} on the installment itself, plus the penalty already
 * paid ({@code paidPenalty}, payments and credit, through the effective-penalty port). Penalty may accrue
 * after an earlier payment resolved interest, so penalty is not replayed: its residual is the net penalty
 * less {@code paidPenalty}. The rest of the lumped total ({@code resolvedAmount − paidPenalty}) was
 * resolved against interest before principal (interest is recognized at the due date, before any
 * resolution reaches the installment), so the engine replays it through INTEREST → PRINCIPAL — the same
 * split the write-off and settlement engines use. New credit goes to the residuals. This bounds each
 * component's journal credit by what is still owed of it (so {@code PIUTANG_*} is never over-credited and
 * the V26 component caps, which count credit, hold) and keeps the lumped
 * {@code paid + settled + written_off <= recognized_total} invariant (V3 {@code assert_installment_amounts}).
 *
 * @param installmentRef           installment the amounts belong to
 * @param periodNo                 1-based period number, used to break ties on identical due dates
 * @param dueDate                  due date; only {@code due_date <= business date} is applicable (ADR-009)
 * @param principalAmount          scheduled principal (cap for PRINCIPAL)
 * @param recognizedInterestAmount interest recognized/billed so far (cap for INTEREST; future scheduled
 *                                 interest is never applicable)
 * @param penaltyAmount            gross cumulative recognized penalty
 * @param penaltyAdjustments       Σ penalty adjustments (waive/reduce), subtracted from the gross penalty
 * @param paidPenalty              penalty already paid (POSTED payment allocations plus credit-paid penalty, the
 *                                 effective-penalty port's {@code paidPenalty}); bounded by the net penalty
 * @param resolvedAmount           lumped {@code paid + settled + written_off} already resolved
 */
public record CreditAllocationInput(UUID installmentRef, int periodNo, LocalDate dueDate,
		BigDecimal principalAmount, BigDecimal recognizedInterestAmount, BigDecimal penaltyAmount,
		BigDecimal penaltyAdjustments, BigDecimal paidPenalty, BigDecimal resolvedAmount) {

	private static final int MONEY_SCALE = 2;

	public CreditAllocationInput {
		Objects.requireNonNull(installmentRef, "installmentRef");
		Objects.requireNonNull(dueDate, "dueDate");
		if (periodNo < 1) {
			throw new IllegalArgumentException("periodNo must be >= 1 but was " + periodNo);
		}
		principalAmount = money("principalAmount", principalAmount);
		recognizedInterestAmount = money("recognizedInterestAmount", recognizedInterestAmount);
		penaltyAmount = money("penaltyAmount", penaltyAmount);
		penaltyAdjustments = money("penaltyAdjustments", penaltyAdjustments);
		paidPenalty = money("paidPenalty", paidPenalty);
		resolvedAmount = money("resolvedAmount", resolvedAmount);

		BigDecimal effectivePenalty = penaltyAmount.subtract(penaltyAdjustments);
		if (effectivePenalty.signum() < 0) {
			throw new IllegalArgumentException("installment " + installmentRef + " has penalty adjustments "
					+ penaltyAdjustments + " above recognized penalty " + penaltyAmount);
		}
		BigDecimal recognizedTotal = principalAmount.add(recognizedInterestAmount).add(effectivePenalty);
		if (resolvedAmount.compareTo(recognizedTotal) > 0) {
			throw new IllegalArgumentException("installment " + installmentRef
					+ " is already resolved beyond its recognized total " + recognizedTotal);
		}
	}

	/** Gross recognized penalty net of adjustments (DM §1.4, invariant 9). */
	public BigDecimal effectivePenalty() {
		return penaltyAmount.subtract(penaltyAdjustments);
	}

	/** Recognized receivable: principal + recognized interest + effective penalty (DM §1.4, invariant 13). */
	public BigDecimal recognizedTotal() {
		return principalAmount.add(recognizedInterestAmount).add(effectivePenalty());
	}

	/** Outstanding receivable this credit may still reduce: {@code recognizedTotal − resolvedAmount}. */
	public BigDecimal outstanding() {
		return recognizedTotal().subtract(resolvedAmount);
	}

	/**
	 * Residual of one component: penalty net of what is already paid of it, then the rest of the lumped
	 * {@code resolvedAmount} replayed through INTEREST → PRINCIPAL. See the record Javadoc for why the
	 * interest/principal split is reconstructed.
	 */
	public BigDecimal residualFor(CreditComponent component) {
		BigDecimal penalty = effectivePenalty();
		BigDecimal consumedPenalty = paidPenalty.min(resolvedAmount).min(penalty);
		BigDecimal afterPenalty = resolvedAmount.subtract(consumedPenalty);
		BigDecimal consumedInterest = afterPenalty.min(recognizedInterestAmount);
		BigDecimal afterInterest = afterPenalty.subtract(consumedInterest);
		BigDecimal consumedPrincipal = afterInterest.min(principalAmount);
		return switch (component) {
			case PENALTY -> penalty.subtract(consumedPenalty);
			case INTEREST -> recognizedInterestAmount.subtract(consumedInterest);
			case PRINCIPAL -> principalAmount.subtract(consumedPrincipal);
		};
	}

	private static BigDecimal money(String name, BigDecimal value) {
		Objects.requireNonNull(value, name);
		BigDecimal normalized = value.setScale(MONEY_SCALE, RoundingMode.UNNECESSARY);
		if (normalized.signum() < 0) {
			throw new IllegalArgumentException(name + " must be >= 0 but was " + normalized);
		}
		return normalized;
	}
}
