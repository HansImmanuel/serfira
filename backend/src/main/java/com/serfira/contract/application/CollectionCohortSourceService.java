package com.serfira.contract.application;

import com.serfira.contract.domain.InstallmentBalance;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * {@code contract}-module implementation of {@link CollectionCohortSourcePort} (T36, ADR-026 D5): selects the
 * installments due in the range from {@link HistoricalReceivablePort}, whose recognized total comes from
 * {@link InstallmentBalance} with penalty netted against the adjustments recorded before the instant.
 *
 * <p>{@code MANDATORY} propagation makes a call outside a transaction fail instead of silently reading from a
 * snapshot of its own.
 */
@Service
public class CollectionCohortSourceService implements CollectionCohortSourcePort {

	private final HistoricalReceivablePort receivables;

	public CollectionCohortSourceService(HistoricalReceivablePort receivables) {
		this.receivables = receivables;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY, readOnly = true)
	public List<CohortReceivableSnapshot> findCohort(LocalDate from, LocalDate to, OffsetDateTime before) {
		Objects.requireNonNull(from, "from");
		Objects.requireNonNull(to, "to");
		Objects.requireNonNull(before, "before");
		if (to.isBefore(from)) {
			throw new IllegalArgumentException("to (" + to + ") must not be before from (" + from + ")");
		}
		List<CohortReceivableSnapshot> snapshots = new ArrayList<>();
		for (HistoricalContract contract : receivables.contractsAsAt(before)) {
			for (HistoricalInstallment installment : contract.installments()) {
				if (installment.dueDate().isBefore(from) || installment.dueDate().isAfter(to)) {
					continue;
				}
				snapshots.add(new CohortReceivableSnapshot(installment.installmentId(),
						installment.balance().recognizedTotal(), installment.settled()));
			}
		}
		return List.copyOf(snapshots);
	}
}
