package com.serfira.auth.application;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cron trigger for the login-failure cleanup, in the Asia/Jakarta zone. The cron value {@code -} disables
 * the trigger (used by tests and controlled maintenance). A run missed while no instance is up is not
 * repeated; the next run deletes everything that became eligible in the meantime.
 */
@Component
public class LoginFailureCleanupScheduler {

	private final LockedLoginFailureCleanupJob job;

	public LoginFailureCleanupScheduler(LockedLoginFailureCleanupJob job) {
		this.job = job;
	}

	@Scheduled(cron = "${serfira.jobs.login-failure-cleanup.cron}", zone = "Asia/Jakarta")
	public void runScheduled() {
		job.run();
	}
}
