package com.serfira.contract.infrastructure;

import com.serfira.contract.domain.credit.CreditComponent;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Σ customer credit applied to one component of one installment (V26, task T46): the per-component view of
 * {@code contract_credit_application} that {@code CreditFundedResolutionService} folds into a
 * {@code CreditFundedResolution}.
 *
 * @param installmentId the installment the credit resolved
 * @param component     the receivable component it resolved
 * @param applied       total of its {@code contract_credit_application.amount} rows, scale-2
 */
public record CreditComponentTotal(UUID installmentId, CreditComponent component, BigDecimal applied) {
}
