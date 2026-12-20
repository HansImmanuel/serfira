package com.serfira.shared.outbox;

import java.time.Duration;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * How long a refused outbox event waits before its next delivery attempt: the initial delay after the first
 * failure, doubled after each further failure, never more than the maximum. With the defaults (5 s, 5 min) and
 * ten attempts, a row spends about twenty minutes retrying before it becomes {@code FAILED}, so a sink outage of
 * several minutes does not fail the events written during it.
 */
@Component
public class OutboxRetryBackoff {

	private final Duration initial;
	private final Duration max;

	public OutboxRetryBackoff(@Value("${serfira.jobs.outbox-publisher.backoff-initial:PT5S}") Duration initial,
			@Value("${serfira.jobs.outbox-publisher.backoff-max:PT5M}") Duration max) {
		Objects.requireNonNull(initial, "initial");
		Objects.requireNonNull(max, "max");
		if (initial.isNegative() || initial.isZero()) {
			throw new IllegalArgumentException("backoff-initial must be positive");
		}
		if (max.compareTo(initial) < 0) {
			throw new IllegalArgumentException("backoff-max must not be shorter than backoff-initial");
		}
		this.initial = initial;
		this.max = max;
	}

	/** The wait after the given number of failed attempts (1 for the first failure). */
	public Duration delayAfter(int failedAttempts) {
		if (failedAttempts < 1) {
			throw new IllegalArgumentException("failedAttempts must be positive");
		}
		Duration delay = initial;
		// The loop stops once the ceiling is reached, so it runs only a few times. Each step checks
		// delay < max - delay before doubling, and clamps to max when it fails. The subtraction cannot
		// overflow because 0 < delay <= max. Doubling directly could overflow Duration when a very large
		// delay is configured.
		for (int attempt = 1; attempt < failedAttempts && delay.compareTo(max) < 0; attempt++) {
			delay = delay.compareTo(max.minus(delay)) < 0 ? delay.multipliedBy(2) : max;
		}
		return delay;
	}
}
