package com.serfira.contract.application;

import com.serfira.contract.domain.ContractStatus;
import com.serfira.contract.domain.InstallmentAging;
import com.serfira.contract.domain.InstallmentBalance;
import com.serfira.contract.infrastructure.ContractCustomerName;
import com.serfira.contract.infrastructure.ContractRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * {@code contract}-module implementation of the two report source ports. For {@link AgingReportSourcePort} it
 * takes the contracts that were ACTIVE at the instant from {@link HistoricalReceivablePort} and emits a snapshot
 * per installment that still owed money, with its days-past-due and outstanding computed by the module's own
 * domain rules ({@link InstallmentAging}, {@link InstallmentBalance}). For {@link OutstandingReportSourcePort} it
 * emits the same snapshots plus the collection cohort, both from one read of the history.
 *
 * <p>{@code outstanding} is net of the penalty adjustments recorded before the instant, so a fully waived but
 * otherwise paid installment nets to zero and lands in no aging bucket.
 *
 * <p>Each row also carries the customer's {@code full_name} (T37), read as scalars by
 * {@link ContractRepository#findCustomerNamesByContractIds} so no PII column is decrypted. A customer's
 * name is written once and never updated, so today's name is also the name at any past instant.
 *
 * <p>{@code MANDATORY} propagation makes a call outside a transaction fail instead of silently reading from a
 * snapshot of its own.
 */
@Service
public class AgingReportSourceService implements AgingReportSourcePort, OutstandingReportSourcePort {

	/** Bind-list size for the name read; PostgreSQL accepts more, but large IN lists plan poorly. */
	private static final int CHUNK_SIZE = 1000;

	private static final Logger LOGGER = LoggerFactory.getLogger(AgingReportSourceService.class);

	private final HistoricalReceivablePort receivables;
	private final ContractRepository contracts;

	public AgingReportSourceService(HistoricalReceivablePort receivables, ContractRepository contracts) {
		this.receivables = receivables;
		this.contracts = contracts;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY, readOnly = true)
	public List<InstallmentAgingSnapshot> findOutstandingInstallments(LocalDate asOf, OffsetDateTime before) {
		Objects.requireNonNull(asOf, "asOf");
		Objects.requireNonNull(before, "before");
		return List.copyOf(owedInstallments(receivables.contractsAsAt(before), asOf));
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY, readOnly = true)
	public OutstandingReportSource readOutstandingReport(LocalDate asOf, LocalDate cohortFrom,
			OffsetDateTime before) {
		Objects.requireNonNull(asOf, "asOf");
		Objects.requireNonNull(cohortFrom, "cohortFrom");
		Objects.requireNonNull(before, "before");
		if (asOf.isBefore(cohortFrom)) {
			throw new IllegalArgumentException("asOf (" + asOf + ") must not be before cohortFrom (" + cohortFrom
					+ ")");
		}
		List<HistoricalContract> history = receivables.contractsAsAt(before);
		return new OutstandingReportSource(owedInstallments(history, asOf), cohort(history, cohortFrom, asOf));
	}

	private List<InstallmentAgingSnapshot> owedInstallments(List<HistoricalContract> history, LocalDate asOf) {
		List<HistoricalContract> active = history.stream()
				.filter(contract -> contract.status() == ContractStatus.ACTIVE).toList();
		Map<UUID, String> customerNames = customerNames(active);
		List<InstallmentAgingSnapshot> snapshots = new ArrayList<>();
		for (HistoricalContract contract : active) {
			String customerName = customerNames.get(contract.contractId());
			if (customerName == null) {
				throw new IllegalStateException("no customer name for active contract " + contract.contractId());
			}
			for (HistoricalInstallment installment : contract.installments()) {
				BigDecimal outstanding = installment.balance().outstanding();
				if (outstanding.signum() == 0) {
					continue;
				}
				if (outstanding.signum() < 0) {
					// A negative outstanding means an over-resolved installment, i.e. corrupted data that the
					// DB-level invariants should have blocked. InstallmentBalance keeps it visible on purpose, so
					// the aging report must not silently drop it: it cannot sit in a bucket (a bucket amount is
					// > 0), but we log it with safe identifiers (never PII) so it is traceable, matching the
					// consistency job's "report, do not hide" stance (story L-3).
					LOGGER.warn("Skipping installment {} of contract {} from aging: outstanding is negative ({}), "
							+ "which indicates corrupted data", installment.installmentId(), contract.contractId(),
							outstanding);
					continue;
				}
				int daysPastDue = InstallmentAging.daysPastDue(installment.dueDate(), contract.gracePeriodDays(),
						asOf);
				snapshots.add(new InstallmentAgingSnapshot(contract.contractId(), contract.contractNo(),
						customerName, installment.dueDate(), daysPastDue, outstanding));
			}
		}
		return snapshots;
	}

	/** The installments due in {@code [from, to]}, both inclusive, of every contract in the history. */
	private static List<CohortReceivableSnapshot> cohort(List<HistoricalContract> history, LocalDate from,
			LocalDate to) {
		List<CohortReceivableSnapshot> snapshots = new ArrayList<>();
		for (HistoricalContract contract : history) {
			for (HistoricalInstallment installment : contract.installments()) {
				if (installment.dueDate().isBefore(from) || installment.dueDate().isAfter(to)) {
					continue;
				}
				snapshots.add(new CohortReceivableSnapshot(installment.installmentId(),
						installment.balance().recognizedTotal(), installment.settled()));
			}
		}
		return snapshots;
	}

	private Map<UUID, String> customerNames(List<HistoricalContract> active) {
		List<UUID> ids = active.stream().map(HistoricalContract::contractId).toList();
		Map<UUID, String> names = new HashMap<>();
		for (int from = 0; from < ids.size(); from += CHUNK_SIZE) {
			List<UUID> chunk = ids.subList(from, Math.min(from + CHUNK_SIZE, ids.size()));
			for (ContractCustomerName name : contracts.findCustomerNamesByContractIds(chunk)) {
				names.put(name.getContractId(), name.getFullName());
			}
		}
		return names;
	}
}
