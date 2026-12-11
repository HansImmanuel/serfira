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
 * Deletes {@code login_failure} rows whose counting window has closed.
 *
 * <p>A row's failures count only inside the window that opened at its first failure ({@code created_at}), and
 * any lock it sets ends when that window closes, so an expired row changes no login outcome. A login that
 * finds one restarts it in place, but the rows of sources that never return (scanners, mistyped scripts, an
 * attacker who gave up) would stay forever. This job deletes them: a row whose window opened more than
 * {@code serfira.auth.lockout.window} ago and that carries no lock still in force. The window is the
 * lockout's own setting rather than a separate retention, so the job and the login rule always agree on
 * which rows are dead.
 *
 * <p>Runs as the SYSTEM actor and records one {@code job_run} row per run, named
 * {@code login-failure-cleanup}. A RUNNING row left by a crashed run is marked abandoned first; the lock
 * guarantees no other run is live. Rows are deleted in keyset pages, each in its own transaction, and a
 * transient {@link DataAccessException} on a page is retried with backoff. An error that escapes marks the
 * run failed with the count so far and is rethrown.
 */
@Service
public class LoginFailureCleanupJob {

	static final String JOB_NAME = "login-failure-cleanup";
	static final int MAX_ATTEMPTS = 5;

	/** Pauses between the {@link #MAX_ATTEMPTS} attempts of a page delete, indexed by {@code attempt - 1}. */
	static final long[] BACKOFF_MILLIS = {50L, 150L, 400L, 1000L};

	private static final Logger LOGGER = LoggerFactory.getLogger(LoginFailureCleanupJob.class);

	private final LoginFailureBatchDeleter batchDeleter;
	private final JobRunService jobRuns;
	private final AuditContext auditContext;
	private final Clock clock;
	private final Sleeper sleeper;
	private final int batchSize;
	private final Duration window;

	public LoginFailureCleanupJob(LoginFailureBatchDeleter batchDeleter, JobRunService jobRuns,
			AuditContext auditContext, Clock clock, Sleeper sleeper,
			@Value("${serfira.jobs.login-failure-cleanup.batch-size:1000}") int batchSize,
			@Value("${serfira.auth.lockout.window:P1D}") Duration window) {
		if (batchSize < 1) {
			throw new IllegalArgumentException("batch-size must be positive");
		}
		Objects.requireNonNull(window, "window");
		if (window.isNegative() || window.isZero()) {
			throw new IllegalArgumentException("serfira.auth.lockout.window must be positive");
		}
		this.batchDeleter = batchDeleter;
		this.jobRuns = jobRuns;
		this.auditContext = auditContext;
		this.clock = clock;
		this.sleeper = sleeper;
		this.batchSize = batchSize;
		this.window = window;
	}

	/** Runs the cleanup as the SYSTEM actor; called by the locked entry point. */
	void run() {
		auditContext.runAs(AuditContext.SYSTEM_USER_ID, this::runAsSystem);
	}

	private void runAsSystem() {
		jobRuns.abandonStaleRuns(List.of(JOB_NAME));

		UUID runId = jobRuns.start(JOB_NAME, clock.today());
		// One instant for the whole run, so every page applies the same rule.
		OffsetDateTime now = clock.now();
		OffsetDateTime windowCutoff = now.minus(window);
		int deleted = 0;
		try {
			// A page that deletes fewer rows than batchSize is the last one. Rows of an account a login holds
			// are skipped, so a run may stop before every eligible row is gone; the next run takes them.
			int page;
			do {
				page = deletePageWithRetry(windowCutoff, now);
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

	private int deletePageWithRetry(OffsetDateTime windowCutoff, OffsetDateTime now) {
		for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
			try {
				return batchDeleter.deletePage(windowCutoff, now, batchSize);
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
