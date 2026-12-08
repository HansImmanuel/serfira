package com.serfira.contract.application;

import com.serfira.contract.infrastructure.ContractRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

/**
 * Implementation of {@link ContractLockPort}. {@code Propagation.MANDATORY}: a row lock is only useful inside the
 * caller's transaction, which holds it until commit or rollback.
 */
@Service
public class ContractLockService implements ContractLockPort {

	private final ContractRepository contracts;

	public ContractLockService(ContractRepository contracts) {
		this.contracts = contracts;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void lockForPayment(UUID contractId) {
		Objects.requireNonNull(contractId, "contractId");
		contracts.findByIdForPayment(contractId).orElseThrow(() -> new ContractNotFoundException(contractId));
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void lockForSettlement(UUID contractId) {
		Objects.requireNonNull(contractId, "contractId");
		contracts.findByIdForSettlement(contractId).orElseThrow(() -> new ContractNotFoundException(contractId));
	}
}
