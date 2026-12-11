package com.serfira.shared.outbox;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cron trigger for the sent-outbox cleanup, in the Asia/Jakarta zone. The cron value {@code -} disables the
 * trigger (used by tests and controlled maintenance). A run missed while no instance is up is not repeated;
 * the next run deletes everything that became eligible in the meantime.
 */
@Component
public class SentOutboxCleanupScheduler {

	private final LockedSentOutboxCleanupJob job;

	public SentOutboxCleanupScheduler(LockedSentOutboxCleanupJob job) {
		this.job = job;
	}

	@Scheduled(cron = "${serfira.jobs.outbox-cleanup.cron}", zone = "Asia/Jakarta")
	public void runScheduled() {
		job.run();
	}
}
