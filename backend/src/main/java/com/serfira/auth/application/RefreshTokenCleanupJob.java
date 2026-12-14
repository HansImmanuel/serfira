package com.serfira.auth.application;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.serfira.shared.clock.Clock;
import com.serfira.shared.job.application.PagedCleanupRunner;

/**
 * Deletes refresh-token rows that expired longer ago than the retention window.
 *
 * <p>Each login and each refresh inserts a row; rotation and logout only revoke the old one. Without this
 * job the table grows by every refresh, forever. A row is deleted once {@code expires_at} lies more than
 * {@code retention} in the past, whether it was revoked or not: until then an expired or revoked token is
 * still recognised as such, and after that the row adds nothing, because an expired token is rejected
 * the same way as an unknown one. A token that has not expired is never deleted.
 *
 * <p>Runs through {@link PagedCleanupRunner}, which records one {@code job_run} row per run, named
 * {@code refresh-token-cleanup}, deletes in pages until a short page, retries a transient failure on a page with
 * backoff, and marks the run failed when an error escapes.
 */
@Service
public class RefreshTokenCleanupJob {

	static final String JOB_NAME = "refresh-token-cleanup";

	private final RefreshTokenBatchDeleter batchDeleter;
	private final PagedCleanupRunner runner;
	private final Clock clock;
	private final int batchSize;
	private final Duration retention;

	public RefreshTokenCleanupJob(RefreshTokenBatchDeleter batchDeleter, PagedCleanupRunner runner, Clock clock,
			@Value("${serfira.jobs.refresh-token-cleanup.batch-size:1000}") int batchSize,
			@Value("${serfira.jobs.refresh-token-cleanup.retention:P1D}") Duration retention) {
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
