package com.serfira.contract.application;

import com.serfira.contract.domain.ContractLifecycleCause;

import java.util.Objects;
import java.util.UUID;

/**
 * The event that resolved installments, passed by the module that recorded it so that a MATURITY close it
 * triggers names its cause in the contract's lifecycle history.
 *
 * @param type the kind of event
 * @param id   the id of the row that records it
 */
public record ContractTransitionCause(ContractLifecycleCause type, UUID id) {

	public ContractTransitionCause {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(id, "id");
	}

	public static ContractTransitionCause payment(UUID paymentId) {
		return new ContractTransitionCause(ContractLifecycleCause.PAYMENT, paymentId);
	}

	/** A credit apply call, identified by its first application, the same id its journal entry carries. */
	public static ContractTransitionCause creditApplication(UUID firstApplicationId) {
		return new ContractTransitionCause(ContractLifecycleCause.CREDIT_APPLICATION, firstApplicationId);
	}

	public static ContractTransitionCause penaltyAdjustment(UUID adjustmentId) {
		return new ContractTransitionCause(ContractLifecycleCause.PENALTY_ADJUSTMENT, adjustmentId);
	}
}
