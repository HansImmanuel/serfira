package com.serfira.contract.application;

import com.serfira.contract.domain.credit.CreditComponent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * How much of one installment's penalty, interest and principal customer credit has resolved (task T46,
 * ADR-019 addendum). Credit applications never write {@code payment_allocation}, so every reader that asks
 * "what is already paid of this component" adds this to the POSTED payment allocations.
 *
 * @param penalty   credit-paid penalty, scale-2, {@code >= 0}
 * @param interest  credit-paid recognized interest, scale-2, {@code >= 0}
 * @param principal credit-paid principal, scale-2, {@code >= 0}
 */
public record CreditFundedResolution(BigDecimal penalty, BigDecimal interest, BigDecimal principal) {

	private static final int MONEY_SCALE = 2;

	/** No credit applied to the installment. */
	public static final CreditFundedResolution ZERO = new CreditFundedResolution(BigDecimal.ZERO, BigDecimal.ZERO,
			BigDecimal.ZERO);

	public CreditFundedResolution {
		penalty = money("penalty", penalty);
		interest = money("interest", interest);
		principal = money("principal", principal);
	}

	/** This resolution with {@code amount} more on {@code component}. */
	public CreditFundedResolution plus(CreditComponent component, BigDecimal amount) {
		Objects.requireNonNull(component, "component");
		return switch (component) {
			case PENALTY -> new CreditFundedResolution(penalty.add(amount), interest, principal);
			case INTEREST -> new CreditFundedResolution(penalty, interest.add(amount), principal);
			case PRINCIPAL -> new CreditFundedResolution(penalty, interest, principal.add(amount));
		};
	}

	private static BigDecimal money(String name, BigDecimal value) {
		Objects.requireNonNull(value, name);
		BigDecimal normalized = value.setScale(MONEY_SCALE, RoundingMode.UNNECESSARY);
		if (normalized.signum() < 0) {
			throw new IllegalArgumentException(name + " must be >= 0 but was " + normalized);
		}
		return normalized;
	}
}
