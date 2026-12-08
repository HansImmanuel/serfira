package com.serfira.auth.application;

import java.time.OffsetDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.serfira.auth.infrastructure.RefreshTokenRepository;

/**
 * Transactional boundary for one page of the refresh-token cleanup.
 *
 * <p>A separate bean rather than a method on {@link RefreshTokenCleanupJob}, so that
 * {@code REQUIRES_NEW} goes through the Spring proxy: each page commits in its own short transaction and
 * never holds locks across the whole table while refreshes and logins keep running.
 */
@Service
public class RefreshTokenBatchDeleter {

	private final RefreshTokenRepository repository;

	public RefreshTokenBatchDeleter(RefreshTokenRepository repository) {
		this.repository = repository;
	}

	/** Deletes up to {@code limit} rows that expired before {@code cutoff}, returning how many were deleted. */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public int deletePage(OffsetDateTime cutoff, int limit) {
		return repository.deleteExpiredBatch(cutoff, limit);
	}
}
