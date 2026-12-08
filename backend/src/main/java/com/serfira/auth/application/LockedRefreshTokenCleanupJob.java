package com.serfira.auth.application;

import net.javacrumbs.shedlock.core.LockAssert;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.stereotype.Service;

/**
 * Single locked entry point for the refresh-token cleanup, shared by the cron trigger and explicit callers.
 * Its own lock name, so it never blocks or is blocked by the other jobs; when another instance already
 * holds the lock, this invocation is skipped rather than queued.
 */
@Service
public class LockedRefreshTokenCleanupJob {

	private final RefreshTokenCleanupJob job;

	public LockedRefreshTokenCleanupJob(RefreshTokenCleanupJob job) {
		this.job = job;
	}

	@SchedulerLock(name = "refresh-token-cleanup",
			lockAtMostFor = "${serfira.jobs.refresh-token-cleanup.lock-at-most-for:PT10M}")
	public void run() {
		LockAssert.assertLocked();
		job.run();
	}
}
