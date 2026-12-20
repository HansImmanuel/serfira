package com.serfira.settlement.application;

import com.serfira.contract.application.SettlementHistoryPort;
import com.serfira.settlement.infrastructure.SettledInstallmentTotal;
import com.serfira.settlement.infrastructure.SettlementAllocationRepository;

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
 * {@link SettlementHistoryPort} over the settlement tables. {@code MANDATORY} propagation makes a call outside
 * a transaction fail instead of silently reading from a snapshot of its own.
 */
@Service
public class SettlementHistoryService implements SettlementHistoryPort {

	private static final int MONEY_SCALE = 2;

	private final SettlementAllocationRepository allocations;

	public SettlementHistoryService(SettlementAllocationRepository allocations) {
		this.allocations = allocations;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY, readOnly = true)
	public Map<UUID, BigDecimal> settledByInstallment(OffsetDateTime before) {
		Objects.requireNonNull(before, "before");
		Map<UUID, BigDecimal> totals = new HashMap<>();
		for (SettledInstallmentTotal total : allocations.sumSettledByInstallmentBefore(before)) {
			totals.put(total.installmentId(), total.amount().setScale(MONEY_SCALE, RoundingMode.UNNECESSARY));
		}
		return totals;
	}

}
