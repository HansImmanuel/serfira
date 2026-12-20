package com.serfira.shared.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** The wait before the next delivery attempt doubles with each failed attempt, up to a ceiling. */
class OutboxRetryBackoffTest {

	private final OutboxRetryBackoff backoff = new OutboxRetryBackoff(Duration.ofSeconds(5), Duration.ofMinutes(5));

	@Test
	void theDelayDoublesFromTheInitialDelayUpToTheMaximum() {
		assertThat(IntStream.rangeClosed(1, 10).mapToObj(backoff::delayAfter).map(Duration::toSeconds))
				.containsExactly(5L, 10L, 20L, 40L, 80L, 160L, 300L, 300L, 300L, 300L);
	}

	@Test
	void aVeryHighAttemptCountStaysAtTheMaximum() {
		assertThat(backoff.delayAfter(Integer.MAX_VALUE)).isEqualTo(Duration.ofMinutes(5));
	}

	@Test
	void aDoublingThatLandsExactlyOnTheMaximumStopsThere() {
		OutboxRetryBackoff exact = new OutboxRetryBackoff(Duration.ofSeconds(5), Duration.ofSeconds(20));

		assertThat(IntStream.rangeClosed(1, 4).mapToObj(exact::delayAfter).map(Duration::toSeconds))
				.containsExactly(5L, 10L, 20L, 20L);
	}

	@Test
	void anExtremeConfiguredDelayIsCappedWithoutOverflowing() {
		// Doubling this initial delay would go past the largest value a Duration can hold.
		Duration initial = Duration.ofSeconds(Long.MAX_VALUE / 2 + 1);
		Duration max = Duration.ofSeconds(Long.MAX_VALUE, 999_999_999);
		OutboxRetryBackoff extreme = new OutboxRetryBackoff(initial, max);

		assertThat(extreme.delayAfter(1)).isEqualTo(initial);
		assertThat(extreme.delayAfter(2)).isEqualTo(max);
		assertThat(extreme.delayAfter(Integer.MAX_VALUE)).isEqualTo(max);
	}

	@Test
	void aMaximumBelowTheInitialDelayIsRejected() {
		assertThatThrownBy(() -> new OutboxRetryBackoff(Duration.ofSeconds(10), Duration.ofSeconds(5)))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void aNonPositiveInitialDelayIsRejected() {
		assertThatThrownBy(() -> new OutboxRetryBackoff(Duration.ZERO, Duration.ofMinutes(5)))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void aNonPositiveAttemptCountIsRejected() {
		assertThatThrownBy(() -> backoff.delayAfter(0)).isInstanceOf(IllegalArgumentException.class);
	}
}
