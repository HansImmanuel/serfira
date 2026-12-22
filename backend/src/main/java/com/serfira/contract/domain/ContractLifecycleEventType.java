package com.serfira.contract.domain;

/** A recorded transition of a contract's status, and the status it leaves the contract in. */
public enum ContractLifecycleEventType {

	ACTIVATED(ContractStatus.ACTIVE),
	CLOSED(ContractStatus.CLOSED),
	REOPENED(ContractStatus.ACTIVE),
	TERMINATED(ContractStatus.TERMINATED);

	private final ContractStatus resultingStatus;

	ContractLifecycleEventType(ContractStatus resultingStatus) {
		this.resultingStatus = resultingStatus;
	}

	public ContractStatus resultingStatus() {
		return resultingStatus;
	}
}
