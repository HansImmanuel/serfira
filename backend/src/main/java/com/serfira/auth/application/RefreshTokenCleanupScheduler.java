package com.serfira.auth.application;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cron trigger for the refresh-token cleanup, in the Asia/Jakarta zone. The cron value {@code -} disables
 * the trigger (used by tests and controlled maintenance). A run missed while no instance is up is not
 * repeated; the next run deletes everything that became eligible in the meantime.
 */
@Component
public class RefreshTokenCleanupScheduler {

	private final LockedRefreshTokenCleanupJob job;

	public RefreshTokenCleanupScheduler(LockedRefreshTokenCleanupJob job) {
		this.job = job;
	}

	@Scheduled(cron = "${serfira.jobs.refresh-token-cleanup.cron}", zone = "Asia/Jakarta")
	public void runScheduled() {
		job.run();
	}
}
