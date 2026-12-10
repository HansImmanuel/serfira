package com.serfira.auth.domain;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lockout arithmetic on {@link LoginFailure}, the per-account, per-source failure state.
 *
 * <p>Failures are counted in a fixed window that opens at the first failure of a sequence
 * ({@code created_at}); reaching the threshold inside it locks the source until that same window closes.
 * Pure unit tests: the window, the expiry reset and the "do not extend an active lock" rule are time-based
 * domain behaviour, so they are exercised here without Spring or PostgreSQL. The database-level
 * serialization of concurrent failures is covered by {@code AuthLockoutIT}.
 */
class LoginFailureTest {

	private static final int MAX_ATTEMPTS = 5;
	private static final Duration WINDOW = Duration.ofDays(1);
	private static final OffsetDateTime NOW =
			OffsetDateTime.of(2026, 11, 16, 9, 0, 0, 0, ZoneOffset.ofHours(7));

	private final LoginFailure failure = new LoginFailure(UUID.randomUUID(), "10.0.0.1", NOW);

	@Test
	void aFreshRecordOpensItsWindowAtCreationWithNoFailuresAndNoLock() {
		assertThat(failure.getCreatedAt()).isEqualTo(NOW);
		assertThat(failure.getFailedAttempts()).isZero();
		assertThat(failure.getLockedUntil()).isNull();
		assertThat(failure.isLockedAt(NOW)).isFalse();
	}

	@Test
	void failuresBelowTheThresholdAccumulateWithoutLocking() {
		assertThat(recordFailure(NOW)).isFalse();
		assertThat(recordFailure(NOW.plusHours(3))).isFalse();

		assertThat(failure.getFailedAttempts()).isEqualTo(2);
		assertThat(failure.getLockedUntil()).isNull();
		assertThat(failure.getCreatedAt()).isEqualTo(NOW);
		assertThat(failure.getUpdatedAt()).isEqualTo(NOW.plusHours(3));
	}

	@Test
	void reachingTheThresholdLocksUntilTheWindowThatOpenedAtTheFirstFailureCloses() {
		for (int attempt = 1; attempt < MAX_ATTEMPTS; attempt++) {
			assertThat(recordFailure(NOW.plusMinutes(attempt))).isFalse();
		}

		assertThat(recordFailure(NOW.plusMinutes(MAX_ATTEMPTS))).isTrue();
		assertThat(failure.getFailedAttempts()).isEqualTo(MAX_ATTEMPTS);
		assertThat(failure.getLockedUntil()).isEqualTo(NOW.plus(WINDOW));
	}

	@Test
	void aThresholdReachedLateInTheWindowStillLocksOnlyUntilTheWindowCloses() {
		for (int attempt = 1; attempt < MAX_ATTEMPTS; attempt++) {
			recordFailure(NOW);
		}

		OffsetDateTime lateInWindow = NOW.plus(WINDOW).minusMinutes(10);
		assertThat(recordFailure(lateInWindow)).isTrue();

		assertThat(failure.getLockedUntil()).isEqualTo(NOW.plus(WINDOW));
		assertThat(failure.isLockedAt(lateInWindow)).isTrue();
		assertThat(failure.isLockedAt(NOW.plus(WINDOW))).isFalse();
	}

	@Test
	void theWindowIsExpiredFromTheInstantItCloses() {
		assertThat(failure.isExpiredAt(WINDOW, NOW.plus(WINDOW).minusNanos(1))).isFalse();
		assertThat(failure.isExpiredAt(WINDOW, NOW.plus(WINDOW))).isTrue();
	}

	@Test
	void failuresLeftBelowTheThresholdAreForgottenOnceTheWindowCloses() {
		for (int attempt = 1; attempt < MAX_ATTEMPTS; attempt++) {
			recordFailure(NOW);
		}

		OffsetDateTime afterWindow = NOW.plus(WINDOW).plusHours(1);
		assertThat(recordFailure(afterWindow)).isFalse();

		assertThat(failure.getFailedAttempts()).isEqualTo(1);
		assertThat(failure.getLockedUntil()).isNull();
		assertThat(failure.getCreatedAt()).isEqualTo(afterWindow);
		assertThat(failure.getUpdatedAt()).isEqualTo(afterWindow);
	}

	@Test
	void aFailureAtTheExactInstantTheWindowClosesStartsAFreshSequence() {
		lock();

		assertThat(recordFailure(NOW.plus(WINDOW))).isFalse();
		assertThat(failure.getFailedAttempts()).isEqualTo(1);
		assertThat(failure.getLockedUntil()).isNull();
		assertThat(failure.getCreatedAt()).isEqualTo(NOW.plus(WINDOW));
	}

	@Test
	void anElapsedLockIsClearedSoTheNextFailureStartsANewWindowAtOne() {
		lock();

		OffsetDateTime afterLock = NOW.plus(WINDOW).plusSeconds(1);

		assertThat(recordFailure(afterLock)).isFalse();
		assertThat(failure.getFailedAttempts()).isEqualTo(1);
		assertThat(failure.getLockedUntil()).isNull();
		assertThat(failure.getCreatedAt()).isEqualTo(afterLock);
	}

	@Test
	void anActiveLockIsNotExtendedByAnInFlightFailure() {
		lock();
		OffsetDateTime lockedUntil = failure.getLockedUntil();

		OffsetDateTime duringLock = NOW.plusHours(5);
		assertThat(recordFailure(duringLock)).isTrue();

		assertThat(failure.getFailedAttempts()).isEqualTo(MAX_ATTEMPTS);
		assertThat(failure.getLockedUntil()).isEqualTo(lockedUntil);
		assertThat(failure.getCreatedAt()).isEqualTo(NOW);
		assertThat(failure.getUpdatedAt()).isEqualTo(NOW);
	}

	@Test
	void aLockLongerThanTheCurrentWindowStaysInForceUntilItsOwnEnd() {
		// A lock written under a longer configured window keeps its stored end after the window shrinks.
		for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
			failure.recordFailure(MAX_ATTEMPTS, Duration.ofDays(2), NOW);
		}

		OffsetDateTime pastShorterWindow = NOW.plus(WINDOW).plusHours(1);
		assertThat(recordFailure(pastShorterWindow)).isTrue();
		assertThat(failure.getLockedUntil()).isEqualTo(NOW.plusDays(2));
		assertThat(failure.getFailedAttempts()).isEqualTo(MAX_ATTEMPTS);
	}

	private boolean recordFailure(OffsetDateTime at) {
		return failure.recordFailure(MAX_ATTEMPTS, WINDOW, at);
	}

	private void lock() {
		for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
			recordFailure(NOW);
		}
		assertThat(failure.isLockedAt(NOW)).isTrue();
	}
}
