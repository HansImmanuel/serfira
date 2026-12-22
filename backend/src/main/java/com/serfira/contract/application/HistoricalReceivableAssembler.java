package com.serfira.contract.application;

import com.serfira.contract.domain.ContractLifecycleEvent;
import com.serfira.contract.infrastructure.ContractCreditApplicationRepository;
import com.serfira.contract.infrastructure.ContractLifecycleEventRepository;
import com.serfira.contract.infrastructure.InstallmentAmountTotal;
import com.serfira.contract.infrastructure.InstallmentRepository;
import com.serfira.contract.infrastructure.InstallmentScheduleRow;
import com.serfira.ledger.application.LedgerHistoryPort;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * {@link HistoricalReceivablePort}: gathers each source's totals before the instant and assembles them per
 * installment. The sources are owned by the modules that record them (ledger, penalty, payment, settlement);
 * this class only joins their answers, and the balance formula stays in {@code InstallmentBalance}.
 *
 * <p>One {@code REPEATABLE_READ} read-only transaction covers every source read, so they all see one database
 * snapshot. When the caller already has a transaction, the reads join it instead, and the caller is the one
 * that must have opened it with that isolation.
 */
@Service
public class HistoricalReceivableAssembler implements HistoricalReceivablePort {

	/** Bind-list size for the schedule read; PostgreSQL accepts more, but large IN lists plan poorly. */
	private static final int CHUNK_SIZE = 1000;
	private static final int MONEY_SCALE = 2;
	private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(MONEY_SCALE);

	private final ContractLifecycleEventRepository lifecycle;
	private final InstallmentRepository installments;
	private final ContractCreditApplicationRepository creditApplications;
	private final LedgerHistoryPort ledger;
	private final PenaltyHistoryPort penalty;
	private final CashResolutionHistoryPort cash;
	private final SettlementHistoryPort settlements;

	public HistoricalReceivableAssembler(ContractLifecycleEventRepository lifecycle,
			InstallmentRepository installments, ContractCreditApplicationRepository creditApplications,
			LedgerHistoryPort ledger, PenaltyHistoryPort penalty, CashResolutionHistoryPort cash,
			SettlementHistoryPort settlements) {
		this.lifecycle = lifecycle;
		this.installments = installments;
		this.creditApplications = creditApplications;
		this.ledger = ledger;
		this.penalty = penalty;
		this.cash = cash;
		this.settlements = settlements;
	}

	@Override
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public List<HistoricalContract> contractsAsAt(OffsetDateTime before) {
		Objects.requireNonNull(before, "before");

		// A contract belongs to the history from its recorded activation on; its status is set by its last event
		// recorded before the instant.
		Map<UUID, OffsetDateTime> activatedAt = new HashMap<>();
		for (ContractLifecycleEvent activation : lifecycle.findActivationsBefore(before)) {
			activatedAt.put(activation.getContractId(), activation.getRecordedAt());
		}
		Map<UUID, ContractLifecycleEvent> lastEvents = new HashMap<>();
		for (ContractLifecycleEvent event : lifecycle.findLastEventPerContractBefore(before)) {
			if (activatedAt.containsKey(event.getContractId())) {
				lastEvents.put(event.getContractId(), event);
			}
		}
		if (lastEvents.isEmpty()) {
			return List.of();
		}

		Map<UUID, BigDecimal> interest = ledger.billedInterestByInstallment(before);
		Map<UUID, PenaltyHistoryPort.PenaltyHistory> penalties = penalty.penaltyByInstallment(before);
		Map<UUID, BigDecimal> paidByCash = cash.cashResolvedByInstallment(before);
		Map<UUID, BigDecimal> paidByCredit = creditAppliedByInstallment(before);
		Map<UUID, BigDecimal> settled = settlements.settledByInstallment(before);

		Map<UUID, List<HistoricalInstallment>> byContract = new HashMap<>();
		Map<UUID, InstallmentScheduleRow> contractRows = new LinkedHashMap<>();
		for (InstallmentScheduleRow row : scheduleRows(new ArrayList<>(lastEvents.keySet()))) {
			contractRows.putIfAbsent(row.contractId(), row);
			PenaltyHistoryPort.PenaltyHistory penaltyHistory = penalties.get(row.installmentId());
			byContract.computeIfAbsent(row.contractId(), id -> new ArrayList<>()).add(new HistoricalInstallment(
					row.installmentId(), row.periodNo(), row.dueDate(), row.principalAmount(),
					amount(interest, row.installmentId()),
					penaltyHistory == null ? ZERO : penaltyHistory.grossAccrued(),
					penaltyHistory == null ? ZERO : penaltyHistory.adjustment(),
					amount(paidByCash, row.installmentId()), amount(paidByCredit, row.installmentId()),
					amount(settled, row.installmentId()), writtenOffBefore(row, before)));
		}

		if (contractRows.size() != lastEvents.size()) {
			// Activation writes the schedule in the same transaction, so an activated contract without one is
			// corrupt data; leaving it out would silently understate the receivable.
			throw new IllegalStateException((lastEvents.size() - contractRows.size())
					+ " activated contract(s) have no installment schedule");
		}
		List<HistoricalContract> contracts = new ArrayList<>();
		for (InstallmentScheduleRow row : contractRows.values()) {
			ContractLifecycleEvent last = lastEvents.get(row.contractId());
			List<HistoricalInstallment> schedule = byContract.get(row.contractId());
			schedule.sort(Comparator.comparingInt(HistoricalInstallment::periodNo));
			contracts.add(new HistoricalContract(row.contractId(), row.contractNo(), row.gracePeriodDays(),
					last.resultingStatus(), last.getClosedReason(), activatedAt.get(row.contractId()),
					last.getRecordedAt(), schedule));
		}
		contracts.sort(Comparator.comparing(HistoricalContract::contractNo));
		return contracts;
	}

	private Map<UUID, BigDecimal> creditAppliedByInstallment(OffsetDateTime before) {
		Map<UUID, BigDecimal> totals = new HashMap<>();
		for (InstallmentAmountTotal total : creditApplications.sumAppliedByInstallmentBefore(before)) {
			totals.put(total.installmentId(), total.amount().setScale(MONEY_SCALE, RoundingMode.UNNECESSARY));
		}
		return totals;
	}

	private List<InstallmentScheduleRow> scheduleRows(List<UUID> contractIds) {
		List<InstallmentScheduleRow> rows = new ArrayList<>();
		for (int from = 0; from < contractIds.size(); from += CHUNK_SIZE) {
			List<UUID> chunk = contractIds.subList(from, Math.min(from + CHUNK_SIZE, contractIds.size()));
			rows.addAll(installments.findScheduleRowsByContractIds(chunk));
		}
		return rows;
	}

	/**
	 * A write-off happens once per installment and stamps its amount and instant together, so the pair is the
	 * complete record of that event: the amount counts from the recorded instant on.
	 */
	private static BigDecimal writtenOffBefore(InstallmentScheduleRow row, OffsetDateTime before) {
		if (row.writtenOffAt() == null || !row.writtenOffAt().isBefore(before)) {
			return ZERO;
		}
		return row.writtenOffAmount().setScale(MONEY_SCALE, RoundingMode.UNNECESSARY);
	}

	private static BigDecimal amount(Map<UUID, BigDecimal> totals, UUID installmentId) {
		return totals.getOrDefault(installmentId, ZERO);
	}
}
