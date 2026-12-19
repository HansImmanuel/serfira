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
