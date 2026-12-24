package com.serfira.contract.application;

import com.serfira.contract.domain.ClosedReason;
import com.serfira.contract.domain.ContractStatus;
import com.serfira.contract.infrastructure.ContractCustomerName;
import com.serfira.contract.infrastructure.ContractRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * How much the report sources read: the recorded history is assembled once per report, and customer names are
 * loaded only for the contracts that were ACTIVE at the cutoff.
 */
class AgingReportSourceServiceTest {

	private static final LocalDate MONTH_START = LocalDate.of(2026, 3, 1);
	private static final LocalDate TODAY = LocalDate.of(2026, 3, 31);
	private static final OffsetDateTime BEFORE = OffsetDateTime.parse("2026-04-01T00:00:00+07:00");
	private static final BigDecimal ZERO = new BigDecimal("0.00");
	private static final BigDecimal PRINCIPAL = new BigDecimal("1000.00");

	private final HistoricalReceivablePort receivables = mock(HistoricalReceivablePort.class);
	private final ContractRepository contracts = mock(ContractRepository.class);
	private final List<Collection<UUID>> nameReads = new ArrayList<>();
	private final AgingReportSourceService service = new AgingReportSourceService(receivables, contracts);

	@Test
	void outstandingReportTakesBothListsFromOneReadOfTheHistory() {
		HistoricalContract active = contract("MF-1", ContractStatus.ACTIVE, MONTH_START.minusDays(1), MONTH_START,
				TODAY, TODAY.plusDays(1));
		HistoricalContract closed = contract("MF-2", ContractStatus.CLOSED, TODAY);
		history(active, closed);

		OutstandingReportSource source = service.readOutstandingReport(TODAY, MONTH_START, BEFORE);

		// Owed: every installment of the ACTIVE contract. Cohort: both ends of the period, whatever the status.
		assertThat(source.owed()).extracting(InstallmentAgingSnapshot::dueDate)
				.containsExactly(MONTH_START.minusDays(1), MONTH_START, TODAY, TODAY.plusDays(1));
		assertThat(source.cohort()).extracting(CohortReceivableSnapshot::installmentId).containsExactly(
				active.installments().get(1).installmentId(), active.installments().get(2).installmentId(),
				closed.installments().get(0).installmentId());
		verify(receivables, times(1)).contractsAsAt(BEFORE);
	}

	@Test
	void namesAreReadOnlyForContractsActiveAtTheCutoff() {
		HistoricalContract active = contract("MF-1", ContractStatus.ACTIVE, TODAY);
		history(active, contract("MF-2", ContractStatus.CLOSED, TODAY),
				contract("MF-3", ContractStatus.TERMINATED, TODAY));

		List<InstallmentAgingSnapshot> owed = service.findOutstandingInstallments(TODAY, BEFORE);

		assertThat(owed).extracting(InstallmentAgingSnapshot::customerName).containsExactly("Customer of MF-1");
		assertThat(nameReads).containsExactly(List.of(active.contractId()));
	}

	@Test
	void namesAreReadInBoundedChunks() {
		HistoricalContract[] book = IntStream.rangeClosed(1, 1001)
				.mapToObj(i -> contract("MF-" + i, ContractStatus.ACTIVE, TODAY)).toArray(HistoricalContract[]::new);
		history(book);

		assertThat(service.findOutstandingInstallments(TODAY, BEFORE)).hasSize(1001);

		assertThat(nameReads).extracting(Collection::size).containsExactly(1000, 1);
	}

	@Test
	void noNameQueryWhenNothingIsActive() {
		history(contract("MF-1", ContractStatus.CLOSED, TODAY));

		assertThat(service.findOutstandingInstallments(TODAY, BEFORE)).isEmpty();

		verify(contracts, never()).findCustomerNamesByContractIds(anyCollection());
	}

	@Test
	void aCohortThatStartsAfterTheReportDateIsRejected() {
		assertThatThrownBy(() -> service.readOutstandingReport(TODAY, TODAY.plusDays(1), BEFORE))
				.isInstanceOf(IllegalArgumentException.class);
		verify(receivables, never()).contractsAsAt(any());
	}

	private void history(HistoricalContract... history) {
		when(receivables.contractsAsAt(BEFORE)).thenReturn(List.of(history));
		when(contracts.findCustomerNamesByContractIds(anyCollection())).thenAnswer(call -> {
			Collection<UUID> ids = List.copyOf(call.<Collection<UUID>>getArgument(0));
			nameReads.add(ids);
			return List.of(history).stream().filter(contract -> ids.contains(contract.contractId()))
					.map(contract -> name(contract.contractId(), "Customer of " + contract.contractNo())).toList();
		});
	}

	private static HistoricalContract contract(String contractNo, ContractStatus status, LocalDate... dueDates) {
		List<HistoricalInstallment> schedule = IntStream.range(0, dueDates.length)
				.mapToObj(i -> new HistoricalInstallment(UUID.randomUUID(), i + 1, dueDates[i], PRINCIPAL, ZERO, ZERO,
						ZERO, ZERO, ZERO, ZERO, ZERO))
				.toList();
		OffsetDateTime recordedAt = BEFORE.minusMonths(3);
		return new HistoricalContract(UUID.randomUUID(), contractNo, 0, status,
				status == ContractStatus.CLOSED ? ClosedReason.values()[0] : null, recordedAt, recordedAt, schedule);
	}

	private static ContractCustomerName name(UUID contractId, String fullName) {
		return new ContractCustomerName() {

			@Override
			public UUID getContractId() {
				return contractId;
			}

			@Override
			public String getFullName() {
				return fullName;
			}
		};
	}
}
