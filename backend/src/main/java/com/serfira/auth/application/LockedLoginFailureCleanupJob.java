package com.serfira.auth.application;

import net.javacrumbs.shedlock.core.LockAssert;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.stereotype.Service;

/**
 * Single locked entry point for the login-failure cleanup, shared by the cron trigger and explicit callers.
 * Its own lock name, so it never blocks or is blocked by the other jobs; when another instance already
 * holds the lock, this invocation is skipped rather than queued.
 */
@Service
public class LockedLoginFailureCleanupJob {

	private final LoginFailureCleanupJob job;

	public LockedLoginFailureCleanupJob(LoginFailureCleanupJob job) {
		this.job = job;
	}

	@SchedulerLock(name = "login-failure-cleanup",
			lockAtMostFor = "${serfira.jobs.login-failure-cleanup.lock-at-most-for:PT10M}")
	public void run() {
		LockAssert.assertLocked();
		job.run();
	}
}
