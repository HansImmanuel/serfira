package com.serfira.contract.application;

import com.serfira.contract.domain.ClosedReason;
import com.serfira.contract.domain.ContractStatus;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * One contract as it stood at an instant: its status from the last lifecycle event recorded before that
 * instant, and its installments' components as recorded before it.
 *
 * @param status       {@code ACTIVE}, {@code CLOSED} or {@code TERMINATED}; a contract not yet activated at the
 *                     instant is not part of the history at all
 * @param closedReason set only when {@code status} is {@code CLOSED}
 * @param activatedAt  when the activation was recorded
 * @param statusSince  when the event that set {@code status} was recorded
 * @param installments the schedule, in period order
 */
public record HistoricalContract(UUID contractId, String contractNo, int gracePeriodDays, ContractStatus status,
		ClosedReason closedReason, OffsetDateTime activatedAt, OffsetDateTime statusSince,
		List<HistoricalInstallment> installments) {

	public HistoricalContract {
		Objects.requireNonNull(contractId, "contractId");
		Objects.requireNonNull(contractNo, "contractNo");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(activatedAt, "activatedAt");
		Objects.requireNonNull(statusSince, "statusSince");
		installments = List.copyOf(installments);
	}
}
