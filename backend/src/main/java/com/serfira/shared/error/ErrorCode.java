package com.serfira.shared.error;

/**
 * Machine-readable error codes from the standard envelope. Module-specific codes (payments, settlement, …)
 * extend this list as those modules are built.
 */
public enum ErrorCode {
	VALIDATION_ERROR,
	UNAUTHORIZED,
	NOT_FOUND,
	CONFLICT,
	CONCURRENT_MODIFICATION,
	FORBIDDEN,
	INTERNAL_ERROR,
	CONTRACT_NOT_FOUND,
	CONTRACT_STATE_INVALID,
	DUPLICATE_CONTRACT,
	PAYMENT_NOT_FOUND,
	INVALID_AS_OF_DATE,
	IDEMPOTENCY_KEY_EXPIRED,
	CREDIT_NOT_APPLICABLE,
	CREDIT_EXCEEDS_BALANCE,
	PENALTY_EXCEEDS_EFFECTIVE,
	STALE_SETTLEMENT_QUOTE,
	SETTLEMENT_QUOTE_EXPIRED,
	SETTLEMENT_QUOTE_ALREADY_EXECUTED,
	CREDIT_EXCEEDS_SETTLEMENT,
	PAYMENT_CREDIT_CONSUMED,
	PAYMENT_NOT_VOIDABLE,
	AUTHENTICATION_CAPACITY_EXCEEDED,
	/** The account is inside a brute-force lockout window (T21b, Addendum §3.1/§3.3). */
	ACCOUNT_LOCKED,
	/** Too many anonymous auth requests from one source in the current window (T47, ADR-023 D8). */
	RATE_LIMITED,
	/** The declared request body exceeds {@code serfira.http.max-request-body-bytes} (T44); answered 413. */
	PAYLOAD_TOO_LARGE
}