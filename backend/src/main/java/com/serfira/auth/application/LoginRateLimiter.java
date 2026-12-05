package com.serfira.auth.application;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.serfira.shared.clock.Clock;

/**
 * Fixed one-minute window per client source for the anonymous auth endpoints (task T47, ADR-023 D8
 * addendum). In memory and per instance: it bounds what one source can make one instance spend on
 * Argon2 verifications and lockout writes, it does not replace an edge limit.
 *
 * <p>The map is a bounded LRU ({@code max-tracked-sources}), so a flood of distinct sources cannot grow
 * it without limit; an evicted source simply starts a fresh window, which only ever errs towards allowing.
 */
@Component
public class LoginRateLimiter {

	private static final Duration WINDOW = Duration.ofMinutes(1);

	private final Clock clock;
	private final int requestsPerWindow;
	private final Map<String, Window> windows;

	public LoginRateLimiter(Clock clock,
			@Value("${serfira.auth.rate-limit.requests-per-minute:20}") int requestsPerWindow,
			@Value("${serfira.auth.rate-limit.max-tracked-sources:10000}") int maxTrackedSources) {
		if (requestsPerWindow < 1) {
			throw new IllegalArgumentException("serfira.auth.rate-limit.requests-per-minute must be at least 1");
		}
		if (maxTrackedSources < 1) {
			throw new IllegalArgumentException("serfira.auth.rate-limit.max-tracked-sources must be at least 1");
		}
		this.clock = Objects.requireNonNull(clock, "clock");
		this.requestsPerWindow = requestsPerWindow;
		this.windows = new LinkedHashMap<>(16, 0.75f, true) {
			@Override
			protected boolean removeEldestEntry(Map.Entry<String, Window> eldest) {
				return size() > maxTrackedSources;
			}
		};
	}

	/** Counts one request from {@code source} and says whether it may proceed. */
	public synchronized Decision tryAcquire(String source) {
		Objects.requireNonNull(source, "source");
		Instant now = clock.now().toInstant();
		Window window = windows.get(source);
		if (window == null || !now.isBefore(window.start().plus(WINDOW))) {
			windows.put(source, new Window(now, 1));
			return Decision.ALLOWED;
		}
		if (window.count() < requestsPerWindow) {
			windows.put(source, new Window(window.start(), window.count() + 1));
			return Decision.ALLOWED;
		}
		long millisLeft = Duration.between(now, window.start().plus(WINDOW)).toMillis();
		return new Decision(false, Math.max(1, (millisLeft + 999) / 1000));
	}

	/** Number of sources currently tracked (bounded by {@code max-tracked-sources}). */
	public synchronized int trackedSources() {
		return windows.size();
	}

	private record Window(Instant start, int count) {
	}

	/**
	 * @param allowed           whether the request may proceed
	 * @param retryAfterSeconds when refused, whole seconds until the source's window ends ({@code >= 1})
	 */
	public record Decision(boolean allowed, long retryAfterSeconds) {

		static final Decision ALLOWED = new Decision(true, 0);
	}
}
