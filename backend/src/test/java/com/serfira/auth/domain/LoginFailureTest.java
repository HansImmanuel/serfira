package com.serfira.auth.domain;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lockout arithmetic on {@link LoginFailure}, the per-account, per-source failure state (T21b, ADR-022 D12;
 * keyed per source since T47).
 *
 * <p>Pure unit tests: the expired-lock reset and the "do not extend an active lock" rule are
 * time-based domain behaviour, so they are exercised here without Spring or PostgreSQL. The
 * database-level serialization of concurrent failures is covered by {@code AuthLockoutIT}.
 */
class LoginFailureTest {

	private static final int MAX_ATTEMPTS = 5;
	private static final Duration WINDOW = Duration.ofMinutes(15);
	private static final OffsetDateTime NOW =
			OffsetDateTime.of(2026, 11, 16, 9, 0, 0, 0, ZoneOffset.ofHours(7));

	private final LoginFailure failure = new LoginFailure(UUID.randomUUID(), "10.0.0.1", NOW);

	@Test
	void aFreshRecordHasNoFailuresAndNoLock() {
		assertThat(failure.getFailedAttempts()).isZero();
		assertThat(failure.getLockedUntil()).isNull();
		assertThat(failure.isLockedAt(NOW)).isFalse();
	}

	@Test
	void failuresBelowTheThresholdAccumulateWithoutLocking() {
		assertThat(recordFailure(NOW)).isFalse();
		assertThat(recordFailure(NOW)).isFalse();

		assertThat(failure.getFailedAttempts()).isEqualTo(2);
		assertThat(failure.getLockedUntil()).isNull();
	}

	@Test
	void reachingTheThresholdLocksForTheConfiguredWindow() {
		for (int attempt = 1; attempt < MAX_ATTEMPTS; attempt++) {
			assertThat(recordFailure(NOW)).isFalse();
		}

		assertThat(recordFailure(NOW)).isTrue();
		assertThat(failure.getFailedAttempts()).isEqualTo(MAX_ATTEMPTS);
		assertThat(failure.getLockedUntil()).isEqualTo(NOW.plus(WINDOW));
	}

	@Test
	void anExpiredLockIsClearedSoTheNextFailureStartsAtOne() {
		lock();

		OffsetDateTime afterWindow = NOW.plus(WINDOW).plusSeconds(1);

		assertThat(recordFailure(afterWindow)).isFalse();
		assertThat(failure.getFailedAttempts()).isEqualTo(1);
		assertThat(failure.getLockedUntil()).isNull();
	}

	@Test
	void aFailureAtTheExactExpiryInstantStartsAFreshSequence() {
		lock();

		assertThat(recordFailure(NOW.plus(WINDOW))).isFalse();
		assertThat(failure.getFailedAttempts()).isEqualTo(1);
		assertThat(failure.getLockedUntil()).isNull();
	}

	@Test
	void anActiveLockIsNotExtendedByAnInFlightFailure() {
		lock();
		OffsetDateTime lockedUntil = failure.getLockedUntil();

		OffsetDateTime duringWindow = NOW.plusMinutes(1);
		assertThat(recordFailure(duringWindow)).isTrue();

		assertThat(failure.getFailedAttempts()).isEqualTo(MAX_ATTEMPTS);
		assertThat(failure.getLockedUntil()).isEqualTo(lockedUntil);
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
