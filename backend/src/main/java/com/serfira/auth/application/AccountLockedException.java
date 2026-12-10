package com.serfira.auth.application;

import java.time.Duration;
import java.time.OffsetDateTime;

import org.springframework.http.HttpStatus;

import com.serfira.shared.error.ErrorCode;
import com.serfira.shared.error.SerfiraException;

/**
 * A login attempt against an account inside a brute-force lockout window (T21b, Addendum §3.1).
 *
 * <p>Deliberately distinguishable from {@link AuthenticationFailedException}: the frontend shows
 * "Account locked, try again in X minutes" (`06_FRONTEND_SPEC.md` §2.1) instead of "Bad
 * credentials". That does disclose whether a username exists to anyone willing to spend the
 * threshold attempts, which ADR-022 addendum D12 accepts — usernames are assigned by an
 * administrator rather than held secret, and the D9 Argon2 semaphore bounds the probing rate.
 */
public class AccountLockedException extends SerfiraException {

	public AccountLockedException(long minutesRemaining) {
		super(ErrorCode.ACCOUNT_LOCKED, HttpStatus.LOCKED,
				"Account locked; try again in " + remaining(Math.max(1, minutesRemaining)));
	}

	/** Hours and minutes once the lock has an hour or more left, so a day-long lock stays readable. */
	private static String remaining(long minutes) {
		long hours = minutes / 60;
		long rest = minutes % 60;
		if (hours == 0) {
			return rest + " minute(s)";
		}
		return rest == 0 ? hours + " hour(s)" : hours + " hour(s) " + rest + " minute(s)";
	}

	/**
	 * Creates the exception for a lock that is still in force, rounding the remaining whole
	 * minutes up so a sub-minute remainder reads as "1 minute" instead of "0".
	 */
	public static AccountLockedException forLockout(OffsetDateTime lockedUntil, OffsetDateTime now) {
		long seconds = Duration.between(now, lockedUntil).getSeconds();
		return new AccountLockedException(Math.max(1, (seconds + 59) / 60));
	}
}
