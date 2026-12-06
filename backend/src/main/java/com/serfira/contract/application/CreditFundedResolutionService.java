package com.serfira.contract.application;

import com.serfira.contract.infrastructure.ContractCreditApplicationRepository;
import com.serfira.contract.infrastructure.CreditComponentTotal;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Implementation of {@link CreditFundedResolutionPort}: one {@code GROUP BY installment_id, component} read
 * of {@code contract_credit_application}. Not {@code @Transactional}: it joins the caller's transaction so
 * the figure is read in the same snapshot as the rest of the caller's state.
 */
@Service
public class CreditFundedResolutionService implements CreditFundedResolutionPort {

	private final ContractCreditApplicationRepository applications;

	public CreditFundedResolutionService(ContractCreditApplicationRepository applications) {
		this.applications = applications;
	}

	@Override
	public Map<UUID, CreditFundedResolution> byInstallment(Collection<UUID> installmentIds) {
		Objects.requireNonNull(installmentIds, "installmentIds");
		Map<UUID, CreditFundedResolution> resolved = new HashMap<>();
		for (UUID installmentId : installmentIds) {
			resolved.put(installmentId, CreditFundedResolution.ZERO);
		}
		if (installmentIds.isEmpty()) {
			return resolved;
		}
		for (CreditComponentTotal total : applications.sumAppliedByInstallmentAndComponent(installmentIds)) {
			CreditFundedResolution current = resolved.getOrDefault(total.installmentId(), CreditFundedResolution.ZERO);
			resolved.put(total.installmentId(), current.plus(total.component(), total.applied()));
		}
		return resolved;
	}
}
