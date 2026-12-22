package com.serfira.payment.application;

import com.serfira.contract.application.CashResolutionHistoryPort;
import com.serfira.payment.infrastructure.PaymentAllocationRepository;
import com.serfira.payment.infrastructure.ResolvedInstallmentTotal;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * {@link CashResolutionHistoryPort} over payment allocations. {@code MANDATORY} propagation makes a call
 * outside a transaction fail instead of silently reading from a snapshot of its own.
 */
@Service
public class CashResolutionHistoryService implements CashResolutionHistoryPort {

	private static final int MONEY_SCALE = 2;

	private final PaymentAllocationRepository allocations;

	public CashResolutionHistoryService(PaymentAllocationRepository allocations) {
		this.allocations = allocations;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY, readOnly = true)
	public Map<UUID, BigDecimal> cashResolvedByInstallment(OffsetDateTime before) {
		Objects.requireNonNull(before, "before");
		Map<UUID, BigDecimal> totals = new HashMap<>();
		for (ResolvedInstallmentTotal total : allocations.sumResolvedByInstallmentBefore(before)) {
			totals.put(total.installmentId(), total.amount().setScale(MONEY_SCALE, RoundingMode.UNNECESSARY));
		}
		return totals;
	}
}
