package com.serfira.shared.outbox;

import net.javacrumbs.shedlock.core.LockAssert;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.stereotype.Service;

/**
 * Single locked entry point for the sent-outbox cleanup, shared by the cron trigger and explicit callers. Its
 * own lock name, so it never blocks or is blocked by the publisher or the other jobs; when another instance
 * already holds the lock, this invocation is skipped rather than queued.
 */
@Service
public class LockedSentOutboxCleanupJob {

	private final SentOutboxCleanupJob job;

	public LockedSentOutboxCleanupJob(SentOutboxCleanupJob job) {
		this.job = job;
	}

	@SchedulerLock(name = "outbox-cleanup",
			lockAtMostFor = "${serfira.jobs.outbox-cleanup.lock-at-most-for:PT10M}")
	public void run() {
		LockAssert.assertLocked();
		job.run();
	}
}
