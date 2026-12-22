package com.serfira.penalty.application;

import com.serfira.contract.application.PenaltyHistoryPort;
import com.serfira.penalty.infrastructure.InstallmentAccrualTotal;
import com.serfira.penalty.infrastructure.InstallmentAdjustmentTotal;
import com.serfira.penalty.infrastructure.PenaltyAccrualRepository;
import com.serfira.penalty.infrastructure.PenaltyAdjustmentRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * {@link PenaltyHistoryPort} over the accrual and adjustment tables. {@code MANDATORY} propagation makes a
 * call outside a transaction fail instead of silently reading from a snapshot of its own.
 */
@Service
public class PenaltyHistoryService implements PenaltyHistoryPort {

	private static final int MONEY_SCALE = 2;
	private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(MONEY_SCALE);

	private final PenaltyAccrualRepository accruals;
	private final PenaltyAdjustmentRepository adjustments;

	public PenaltyHistoryService(PenaltyAccrualRepository accruals, PenaltyAdjustmentRepository adjustments) {
		this.accruals = accruals;
		this.adjustments = adjustments;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY, readOnly = true)
	public Map<UUID, PenaltyHistory> penaltyByInstallment(OffsetDateTime before) {
		Objects.requireNonNull(before, "before");
		Map<UUID, BigDecimal> accrued = new HashMap<>();
		for (InstallmentAccrualTotal total : accruals.sumAccruedByInstallmentBefore(before)) {
			accrued.put(total.installmentId(), money(total.accrued()));
		}
		Map<UUID, BigDecimal> adjusted = new HashMap<>();
		for (InstallmentAdjustmentTotal total : adjustments.sumAdjustmentsByInstallmentBefore(before)) {
			adjusted.put(total.installmentId(), money(total.adjustment()));
		}
		Set<UUID> installmentIds = new HashSet<>(accrued.keySet());
		installmentIds.addAll(adjusted.keySet());
		Map<UUID, PenaltyHistory> history = new HashMap<>();
		for (UUID installmentId : installmentIds) {
			history.put(installmentId, new PenaltyHistory(accrued.getOrDefault(installmentId, ZERO),
					adjusted.getOrDefault(installmentId, ZERO)));
		}
		return history;
	}

	private static BigDecimal money(BigDecimal value) {
		return value.setScale(MONEY_SCALE, RoundingMode.UNNECESSARY);
	}
}
