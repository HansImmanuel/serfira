package com.serfira.contract.application;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * The {@code contract}-owned read of credit-funded resolution per installment and component (task T46,
 * ADR-019 addendum). Consumed by the effective-penalty port (credit-paid penalty is penalty already paid)
 * and, through {@link InstallmentReceivable}, by the payment engine (credit-funded amounts are already
 * allocated).
 */
public interface CreditFundedResolutionPort {

	/**
	 * Credit applied to each of the given installments, per component, in one query. Every requested id is in
	 * the result; an installment no credit was applied to maps to {@link CreditFundedResolution#ZERO}.
	 */
	Map<UUID, CreditFundedResolution> byInstallment(Collection<UUID> installmentIds);
}
