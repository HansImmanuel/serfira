package com.serfira.auth.application;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import com.serfira.shared.audit.AuditContext;
import com.serfira.shared.clock.Clock;
import com.serfira.shared.concurrency.Sleeper;
import com.serfira.shared.job.application.JobRunService;

/**
 * Deletes refresh-token rows that expired longer ago than the retention window.
 *
 * <p>Each login and each refresh inserts a row; rotation and logout only revoke the old one. Without this
 * job the table grows by every refresh, forever. A row is deleted once {@code expires_at} lies more than
 * {@code retention} in the past, whether it was revoked or not: until then an expired or revoked token is
 * still recognised as such, and after that the row adds nothing, because an expired token is rejected
 * the same way as an unknown one. A token that has not expired is never deleted.
 *
 * <p>Runs as the SYSTEM actor and records one {@code job_run} row per run, named
 * {@code refresh-token-cleanup}. A RUNNING row left by a crashed run is marked abandoned first; the
 * lock guarantees no other run is live. Rows are deleted in keyset pages, each in its own transaction, and
 * a transient {@link DataAccessException} on a page is retried with backoff. An error that escapes marks
 * the run failed with the count so far and is rethrown.
 */
@Service
public class RefreshTokenCleanupJob {

	static final String JOB_NAME = "refresh-token-cleanup";
	static final int MAX_ATTEMPTS = 5;

	/** Pauses between the {@link #MAX_ATTEMPTS} attempts of a page delete, indexed by {@code attempt - 1}. */
	static final long[] BACKOFF_MILLIS = {50L, 150L, 400L, 1000L};

	private static final Logger LOGGER = LoggerFactory.getLogger(RefreshTokenCleanupJob.class);

	private final RefreshTokenBatchDeleter batchDeleter;
	private final JobRunService jobRuns;
	private final AuditContext auditContext;
	private final Clock clock;
	private final Sleeper sleeper;
	private final int batchSize;
	private final Duration retention;

	public RefreshTokenCleanupJob(RefreshTokenBatchDeleter batchDeleter, JobRunService jobRuns,
			AuditContext auditContext, Clock clock, Sleeper sleeper,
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
		this.jobRuns = jobRuns;
		this.auditContext = auditContext;
		this.clock = clock;
		this.sleeper = sleeper;
		this.batchSize = batchSize;
		this.retention = retention;
	}

	/** Runs the cleanup as the SYSTEM actor; called by the locked entry point. */
	void run() {
		auditContext.runAs(AuditContext.SYSTEM_USER_ID, this::runAsSystem);
	}

	private void runAsSystem() {
		jobRuns.abandonStaleRuns(List.of(JOB_NAME));

		UUID runId = jobRuns.start(JOB_NAME, clock.today());
		// One cutoff for the whole run, so every page applies the same rule.
		OffsetDateTime cutoff = clock.now().minus(retention);
		int deleted = 0;
		try {
			// A page that deletes fewer rows than batchSize is the last one.
			int page;
			do {
				page = deletePageWithRetry(cutoff);
				deleted += page;
			} while (page == batchSize);

			// Inside the try, so a failure to record completion still finalizes the row below.
			jobRuns.complete(runId, deleted, 0);
		} catch (RuntimeException failure) {
			try {
				jobRuns.failHard(runId, deleted, 0);
			} catch (RuntimeException finalizationFailure) {
				failure.addSuppressed(finalizationFailure);
			}
			throw failure;
		}
	}

	private int deletePageWithRetry(OffsetDateTime cutoff) {
		for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
			try {
				return batchDeleter.deletePage(cutoff, batchSize);
			} catch (DataAccessException failure) {
				if (attempt < MAX_ATTEMPTS) {
					LOGGER.warn("Retrying {} page delete after attempt {} ({})",
							JOB_NAME, attempt, failure.getClass().getSimpleName());
					sleeper.sleep(BACKOFF_MILLIS[attempt - 1]);
					continue;
				}
				LOGGER.error("{} page delete failed after {} attempt(s) ({})",
						JOB_NAME, attempt, failure.getClass().getName());
				throw failure;
			}
		}
		throw new IllegalStateException("unreachable retry state");
	}
}
