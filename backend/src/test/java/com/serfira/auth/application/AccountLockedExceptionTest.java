package com.serfira.auth.application;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The 423 message states the remaining lock in hours and minutes, so a lock of up to a day reads as
 * "23 hour(s) 50 minute(s)" rather than a four-digit minute count.
 */
class AccountLockedExceptionTest {

	private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 10, 9, 0, 0, 0, ZoneOffset.ofHours(7));

	@Test
	void underAnHourIsStatedInMinutes() {
		assertThat(messageFor(NOW.plusMinutes(12))).isEqualTo("Account locked; try again in 12 minute(s)");
	}

	@Test
	void aSubMinuteRemainderRoundsUpToOneMinute() {
		assertThat(messageFor(NOW.plusSeconds(5))).isEqualTo("Account locked; try again in 1 minute(s)");
	}

	@Test
	void aRemainderOfAnHourOrMoreIsStatedInHoursAndMinutes() {
		assertThat(messageFor(NOW.plusHours(23).plusMinutes(50)))
				.isEqualTo("Account locked; try again in 23 hour(s) 50 minute(s)");
	}

	@Test
	void wholeHoursOmitTheMinutes() {
		assertThat(messageFor(NOW.plusHours(24))).isEqualTo("Account locked; try again in 24 hour(s)");
	}

	@Test
	void partialMinutesRoundUpAcrossTheHourBoundary() {
		assertThat(messageFor(NOW.plusMinutes(59).plusSeconds(1)))
				.isEqualTo("Account locked; try again in 1 hour(s)");
	}

	private static String messageFor(OffsetDateTime lockedUntil) {
		return AccountLockedException.forLockout(lockedUntil, NOW).getMessage();
	}
}
