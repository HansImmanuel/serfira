package com.serfira.auth.application;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import com.serfira.shared.clock.FixedClock;

import static org.assertj.core.api.Assertions.assertThat;

class LoginRateLimiterTest {

	private final FixedClock clock = new FixedClock(OffsetDateTime.of(2026, 12, 5, 10, 0, 0, 0, ZoneOffset.ofHours(7)));

	@Test
	void allowsTheLimitThenRefusesWithTheSecondsLeftInTheWindow() {
		LoginRateLimiter limiter = new LoginRateLimiter(clock, 3, 100);
		for (int request = 1; request <= 3; request++) {
			assertThat(limiter.tryAcquire("10.0.0.1").allowed()).isTrue();
		}
		clock.advanceBy(Duration.ofSeconds(20));

		LoginRateLimiter.Decision refused = limiter.tryAcquire("10.0.0.1");

		assertThat(refused.allowed()).isFalse();
		assertThat(refused.retryAfterSeconds()).isEqualTo(40);
	}

	@Test
	void aNewWindowStartsOnceTheMinuteHasPassed() {
		LoginRateLimiter limiter = new LoginRateLimiter(clock, 1, 100);
		assertThat(limiter.tryAcquire("10.0.0.1").allowed()).isTrue();
		assertThat(limiter.tryAcquire("10.0.0.1").allowed()).isFalse();

		clock.advanceBy(Duration.ofSeconds(60));

		assertThat(limiter.tryAcquire("10.0.0.1").allowed()).isTrue();
	}

	@Test
	void sourcesAreCountedSeparately() {
		LoginRateLimiter limiter = new LoginRateLimiter(clock, 1, 100);
		assertThat(limiter.tryAcquire("10.0.0.1").allowed()).isTrue();

		assertThat(limiter.tryAcquire("10.0.0.2").allowed()).isTrue();
	}

	@Test
	void tracksAtMostTheConfiguredNumberOfSources() {
		LoginRateLimiter limiter = new LoginRateLimiter(clock, 5, 3);
		for (int source = 1; source <= 10; source++) {
			limiter.tryAcquire("10.0.0." + source);
			assertThat(limiter.trackedSources()).isLessThanOrEqualTo(3);
		}
		assertThat(limiter.trackedSources()).isEqualTo(3);
	}
}
