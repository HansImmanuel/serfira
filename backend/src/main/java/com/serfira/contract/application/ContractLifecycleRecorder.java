package com.serfira.contract.application;

import com.serfira.contract.domain.Contract;
import com.serfira.contract.domain.ContractLifecycleCause;
import com.serfira.contract.domain.ContractLifecycleEvent;
import com.serfira.contract.infrastructure.ContractLifecycleEventRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Writes the lifecycle event of each contract status transition, in the transaction of the transition. Every
 * call site that changes {@code contract.status} calls this right after the change; a deferred database
 * trigger rejects the commit if the status and the last event disagree.
 *
 * <p>The sequence number follows the contract's last event. Transitions of one contract are already serialized
 * by the contract's optimistic version, and the {@code (contract_id, sequence_no)} unique key rejects a
 * concurrent duplicate if that ever failed.
 */
@Component
public class ContractLifecycleRecorder {

	private final ContractLifecycleEventRepository events;

	ContractLifecycleRecorder(ContractLifecycleEventRepository events) {
		this.events = events;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	void recordActivation(Contract contract, OffsetDateTime activatedAt) {
		events.save(ContractLifecycleEvent.activated(contract.getId(), activatedAt));
	}

	@Transactional(propagation = Propagation.MANDATORY)
	void recordMaturityClose(Contract contract, ContractTransitionCause cause, OffsetDateTime closedAt) {
		Objects.requireNonNull(cause, "cause");
		events.save(ContractLifecycleEvent.closed(contract.getId(), nextSequence(contract.getId()),
				contract.getClosedReason(), cause.type(), cause.id(), closedAt));
	}

	@Transactional(propagation = Propagation.MANDATORY)
	void recordSettlementClose(Contract contract, UUID settlementId, OffsetDateTime closedAt) {
		events.save(ContractLifecycleEvent.closed(contract.getId(), nextSequence(contract.getId()),
				contract.getClosedReason(), ContractLifecycleCause.SETTLEMENT, settlementId, closedAt));
	}

	@Transactional(propagation = Propagation.MANDATORY)
	void recordReopen(Contract contract, UUID voidedPaymentId, OffsetDateTime reopenedAt) {
		events.save(ContractLifecycleEvent.reopened(contract.getId(), nextSequence(contract.getId()),
				voidedPaymentId, reopenedAt));
	}

	@Transactional(propagation = Propagation.MANDATORY)
	void recordTermination(Contract contract, OffsetDateTime terminatedAt) {
		events.save(ContractLifecycleEvent.terminated(contract.getId(), nextSequence(contract.getId()),
				terminatedAt));
	}

	private int nextSequence(UUID contractId) {
		return events.findTopByContractIdOrderBySequenceNoDesc(contractId)
				.map(last -> last.getSequenceNo() + 1)
				.orElseThrow(() -> new IllegalStateException("contract " + contractId
						+ " changes status but has no recorded activation"));
	}
}
