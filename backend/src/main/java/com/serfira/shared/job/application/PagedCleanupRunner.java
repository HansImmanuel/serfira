package com.serfira.shared.job.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import com.serfira.shared.audit.AuditContext;
import com.serfira.shared.clock.Clock;
import com.serfira.shared.concurrency.Sleeper;

/**
 * The run lifecycle shared by the batch cleanup jobs, which differ only in their job name, batch size and
 * what one page delete removes.
 *
 * <p>A run executes as the SYSTEM actor and records one {@code job_run} row under the job's name. A RUNNING
 * row of that name left by a crashed run is marked abandoned first: the job's ShedLock guarantees that no
 * other run is live. Rows are then deleted in pages, each page in its own transaction (the job's batch
 * deleter is {@code REQUIRES_NEW}), until a page deletes fewer rows than the batch size. A transient
 * {@link DataAccessException} on a page is retried with backoff. The run completes with the number of rows
 * deleted; {@code records_failed} is always 0, because a delete has no per-row failure.
 *
 * <p>An error that escapes after the run row is started, including a failure to build the page delete or to
 * record completion, marks the run failed with the count so far and is rethrown, so a failed run is never left
 * RUNNING and never passes silently. If marking it failed throws as well, that error is attached to the
 * original as a suppressed exception.
 */
@Service
public class PagedCleanupRunner {

	static final int MAX_ATTEMPTS = 5;

	/** Pauses between the {@link #MAX_ATTEMPTS} attempts of a page delete, indexed by {@code attempt - 1}. */
	static final long[] BACKOFF_MILLIS = {50L, 150L, 400L, 1000L};

	private static final Logger LOGGER = LoggerFactory.getLogger(PagedCleanupRunner.class);

	private final JobRunService jobRuns;
	private final AuditContext auditContext;
	private final Clock clock;
	private final Sleeper sleeper;

	public PagedCleanupRunner(JobRunService jobRuns, AuditContext auditContext, Clock clock, Sleeper sleeper) {
		this.jobRuns = jobRuns;
		this.auditContext = auditContext;
		this.clock = clock;
		this.sleeper = sleeper;
	}

	/** Deletes at most {@code limit} rows in one transaction and returns how many it deleted. */
	@FunctionalInterface
	public interface PageDelete {

		int deletePage(int limit);
	}

	/**
	 * Runs one cleanup.
	 *
	 * @param jobName    the {@code job_run} name of the job
	 * @param batchSize  the page size; a shorter page ends the run
	 * @param pageDelete called once per run, after the run row is started, to build the page delete for this
	 *                   run. A job that deletes by a cutoff computes it here, so every page of the run applies
	 *                   the same rule.
	 */
	public void run(String jobName, int batchSize, Supplier<PageDelete> pageDelete) {
		Objects.requireNonNull(jobName, "jobName");
		Objects.requireNonNull(pageDelete, "pageDelete");
		if (batchSize < 1) {
			throw new IllegalArgumentException("batch-size must be positive");
		}
		auditContext.runAs(AuditContext.SYSTEM_USER_ID, () -> runAsSystem(jobName, batchSize, pageDelete));
	}

	private void runAsSystem(String jobName, int batchSize, Supplier<PageDelete> pageDeleteFactory) {
		jobRuns.abandonStaleRuns(List.of(jobName));

		UUID runId = jobRuns.start(jobName, clock.today());
		int deleted = 0;
		try {
			// Built inside the try: the run row exists now, so a failure here must still finalize it.
			PageDelete pageDelete = pageDeleteFactory.get();

			// A page that deletes fewer rows than batchSize is the last one.
			int page;
			do {
				page = deletePageWithRetry(jobName, batchSize, pageDelete);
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

	private int deletePageWithRetry(String jobName, int batchSize, PageDelete pageDelete) {
		for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
			try {
				return pageDelete.deletePage(batchSize);
			} catch (DataAccessException failure) {
				if (attempt < MAX_ATTEMPTS) {
					LOGGER.warn("Retrying {} page delete after attempt {} ({})",
							jobName, attempt, failure.getClass().getSimpleName());
					sleeper.sleep(BACKOFF_MILLIS[attempt - 1]);
					continue;
				}
				LOGGER.error("{} page delete failed after {} attempt(s) ({})",
						jobName, attempt, failure.getClass().getName());
				throw failure;
			}
		}
		throw new IllegalStateException("unreachable retry state");
	}
}
