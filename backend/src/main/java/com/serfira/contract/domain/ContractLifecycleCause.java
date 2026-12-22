package com.serfira.contract.domain;

/**
 * What caused a contract status transition. Except for {@link #ACTIVATION}, {@link #WRITE_OFF} and
 * {@link #UNRECORDED}, the event also carries the id of the causing row: the payment, the first credit
 * application of the apply call, the penalty adjustment, the settlement, or the voided payment.
 */
public enum ContractLifecycleCause {

	ACTIVATION,
	PAYMENT,
	CREDIT_APPLICATION,
	PENALTY_ADJUSTMENT,
	SETTLEMENT,
	PAYMENT_VOID,
	WRITE_OFF,
	/** A close recorded before the lifecycle history existed, whose cause is not recorded anywhere. */
	UNRECORDED
}
