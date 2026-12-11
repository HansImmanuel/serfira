package com.serfira.shared.outbox;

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
 * Deletes {@code SENT} outbox events whose delivery lies further in the past than the retention window.
 *
 * <p>The publisher marks each delivered event {@code SENT} with {@code sent_at} and never deletes it, so the
 * table grew by every business transition, forever. A {@code SENT} row is deleted once {@code sent_at} lies
 * more than {@code retention} in the past; until then it stays available to investigate what was published.
 * {@code PENDING} and {@code FAILED} rows are never deleted, however old: they have not been delivered, and a
 * {@code FAILED} row waits for an operator to re-drive it.
 *
 * <p>Runs as the SYSTEM actor and records one {@code job_run} row per run, named {@code outbox-cleanup}. A
 * RUNNING row left by a crashed run is marked abandoned first; the lock guarantees no other run is live. Rows
 * are deleted in keyset pages, each in its own transaction, and a transient {@link DataAccessException} on a
 * page is retried with backoff. An error that escapes marks the run failed with the count so far and is
 * rethrown.
 */
@Service
public class SentOutboxCleanupJob {

	static final String JOB_NAME = "outbox-cleanup";
	static final int MAX_ATTEMPTS = 5;

	/** Pauses between the {@link #MAX_ATTEMPTS} attempts of a page delete, indexed by {@code attempt - 1}. */
	static final long[] BACKOFF_MILLIS = {50L, 150L, 400L, 1000L};

	private static final Logger LOGGER = LoggerFactory.getLogger(SentOutboxCleanupJob.class);

	private final SentOutboxBatchDeleter batchDeleter;
	private final JobRunService jobRuns;
	private final AuditContext auditContext;
	private final Clock clock;
	private final Sleeper sleeper;
	private final int batchSize;
	private final Duration retention;

	public SentOutboxCleanupJob(SentOutboxBatchDeleter batchDeleter, JobRunService jobRuns,
			AuditContext auditContext, Clock clock, Sleeper sleeper,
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
			// A page that deletes fewer rows than batchSize is the last one. A row another transaction holds is
			// skipped, so a run may stop before every eligible row is gone; the next run takes it.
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
