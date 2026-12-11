package com.serfira.shared.outbox;

import java.time.OffsetDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional boundary for one page of the sent-outbox cleanup.
 *
 * <p>A separate bean rather than a method on {@link SentOutboxCleanupJob}, so that {@code REQUIRES_NEW} goes
 * through the Spring proxy: each page commits in its own short transaction and never holds row locks across
 * the whole table while the publisher keeps claiming {@code PENDING} rows.
 */
@Service
public class SentOutboxBatchDeleter {

	private final OutboxEventRepository repository;

	public SentOutboxBatchDeleter(OutboxEventRepository repository) {
		this.repository = repository;
	}

	/** Deletes up to {@code limit} rows sent before {@code cutoff}, returning how many were deleted. */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public int deletePage(OffsetDateTime cutoff, int limit) {
		return repository.deleteSentBatch(cutoff, limit);
	}
}
