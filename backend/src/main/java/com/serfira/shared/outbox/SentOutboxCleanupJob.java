package com.serfira.shared.outbox;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.serfira.shared.clock.Clock;
import com.serfira.shared.job.application.PagedCleanupRunner;

/**
 * Deletes {@code SENT} outbox events whose delivery lies further in the past than the retention window.
 *
 * <p>The publisher marks each delivered event {@code SENT} with {@code sent_at} and never deletes it, so the
 * table grew by every business transition, forever. A {@code SENT} row is deleted once {@code sent_at} lies
 * more than {@code retention} in the past; until then it stays available to investigate what was published.
 * {@code PENDING} and {@code FAILED} rows are never deleted, however old: they have not been delivered, and a
 * {@code FAILED} row waits for an operator to re-drive it.
 *
 * <p>Runs through {@link PagedCleanupRunner}, which records one {@code job_run} row per run, named
 * {@code outbox-cleanup}, deletes in pages until a short page, retries a transient failure on a page with
 * backoff, and marks the run failed when an error escapes.
 */
@Service
public class SentOutboxCleanupJob {

	static final String JOB_NAME = "outbox-cleanup";

	private final SentOutboxBatchDeleter batchDeleter;
	private final PagedCleanupRunner runner;
	private final Clock clock;
	private final int batchSize;
	private final Duration retention;

	public SentOutboxCleanupJob(SentOutboxBatchDeleter batchDeleter, PagedCleanupRunner runner, Clock clock,
			@Value("${serfira.jobs.outbox-cleanup.batch-size:1000}") int batchSize,
			@Value("${serfira.jobs.outbox-cleanup.retention:P7D}") Duration retention) {
		if (batchSize < 1) {
			throw new IllegalArgumentException("batch-size must be positive");
		}
		Objects.requireNonNull(retention, "retention");
		if (retention.isNegative()) {
			throw new IllegalArgumentException("retention must not be negative");
		}
		this.batchDeleter = batchDeleter;
		this.runner = runner;
		this.clock = clock;
		this.batchSize = batchSize;
		this.retention = retention;
	}

	/** Runs the cleanup as the SYSTEM actor; called by the locked entry point. */
	void run() {
		runner.run(JOB_NAME, batchSize, () -> {
			// One cutoff for the whole run, so every page applies the same rule.
			OffsetDateTime cutoff = clock.now().minus(retention);
			return limit -> batchDeleter.deletePage(cutoff, limit);
		});
	}
}
