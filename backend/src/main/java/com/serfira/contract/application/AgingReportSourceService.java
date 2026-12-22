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
 * {@code contract}-module implementation of {@link AgingReportSourcePort}: takes the contracts that were ACTIVE
 * at the instant from {@link HistoricalReceivablePort} and emits a snapshot per installment that still owed
 * money, with its days-past-due and outstanding computed by the module's own domain rules
 * ({@link InstallmentAging}, {@link InstallmentBalance}).
 *
 * <p>{@code outstanding} is net of the penalty adjustments recorded before the instant, so a fully waived but
 * otherwise paid installment nets to zero and lands in no aging bucket.
 *
 * <p>Each row also carries the customer's {@code full_name} (T37), read as scalars by
 * {@link ContractRepository#findActivatedContractCustomerNames()} so no PII column is decrypted. A customer's
 * name is written once and never updated, so today's name is also the name at any past instant.
 *
 * <p>{@code MANDATORY} propagation makes a call outside a transaction fail instead of silently reading from a
 * snapshot of its own.
 */
@Service
public class AgingReportSourceService implements AgingReportSourcePort {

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
		Map<UUID, String> customerNames = new HashMap<>();
		for (ContractCustomerName name : contracts.findActivatedContractCustomerNames()) {
			customerNames.put(name.getContractId(), name.getFullName());
		}
		List<InstallmentAgingSnapshot> snapshots = new ArrayList<>();
		for (HistoricalContract contract : receivables.contractsAsAt(before)) {
			if (contract.status() != ContractStatus.ACTIVE) {
				continue;
			}
			String customerName = customerNames.get(contract.contractId());
			if (customerName == null) {
				throw new IllegalStateException("no customer name for activated contract " + contract.contractId());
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
		return List.copyOf(snapshots);
	}
}
