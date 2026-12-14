package com.serfira.auth.application;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.serfira.shared.clock.Clock;
import com.serfira.shared.job.application.PagedCleanupRunner;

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
 * <p>Runs through {@link PagedCleanupRunner}, which records one {@code job_run} row per run, named
 * {@code login-failure-cleanup}, deletes in pages until a short page, retries a transient failure on a page with
 * backoff, and marks the run failed when an error escapes.
 */
@Service
public class LoginFailureCleanupJob {

	static final String JOB_NAME = "login-failure-cleanup";

	private final LoginFailureBatchDeleter batchDeleter;
	private final PagedCleanupRunner runner;
	private final Clock clock;
	private final int batchSize;
	private final Duration window;

	public LoginFailureCleanupJob(LoginFailureBatchDeleter batchDeleter, PagedCleanupRunner runner, Clock clock,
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
		this.runner = runner;
		this.clock = clock;
		this.batchSize = batchSize;
		this.window = window;
	}

	/**
	 * Runs the cleanup as the SYSTEM actor; called by the locked entry point. Rows of an account a login holds
	 * are skipped, so a run may stop before every eligible row is gone; the next run takes them.
	 */
	void run() {
		runner.run(JOB_NAME, batchSize, () -> {
			// One instant for the whole run, so every page applies the same rule.
			OffsetDateTime now = clock.now();
			OffsetDateTime windowCutoff = now.minus(window);
			return limit -> batchDeleter.deletePage(windowCutoff, now, limit);
		});
	}
}
