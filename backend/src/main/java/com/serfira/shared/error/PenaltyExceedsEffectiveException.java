package com.serfira.shared.error;

import org.springframework.http.HttpStatus;

/**
 * 409 - a penalty waive/reduce asked for more than the installment's remaining effective penalty (T40).
 *
 * <p>Deliberately not the generic {@code CONFLICT}: on the idempotent write endpoints {@code CONFLICT} means
 * "this {@code Idempotency-Key} was already used for a different request" (ADR-017), which a client must
 * treat as a spent key. This is an ordinary business rejection - the adjustment rolled back with its claim,
 * so the same key stays usable for a corrected amount (as {@link CreditExceedsBalanceException}).
 */
public final class PenaltyExceedsEffectiveException extends SerfiraException {

	public PenaltyExceedsEffectiveException(String message) {
		super(ErrorCode.PENALTY_EXCEEDS_EFFECTIVE, HttpStatus.CONFLICT, message);
	}
}
