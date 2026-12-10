package com.serfira.auth.application;

import java.time.OffsetDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.serfira.auth.infrastructure.LoginFailureRepository;

/**
 * Transactional boundary for one page of the login-failure cleanup.
 *
 * <p>A separate bean rather than a method on {@link LoginFailureCleanupJob}, so that {@code REQUIRES_NEW}
 * goes through the Spring proxy: each page commits in its own short transaction, so the {@code app_user}
 * row locks it takes are held only briefly while logins keep running.
 */
@Service
public class LoginFailureBatchDeleter {

	private final LoginFailureRepository repository;

	public LoginFailureBatchDeleter(LoginFailureRepository repository) {
		this.repository = repository;
	}

	/** Deletes up to {@code limit} rows that went stale before {@code cutoff}, returning how many were deleted. */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public int deletePage(OffsetDateTime cutoff, int limit) {
		return repository.deleteStaleBatch(cutoff, limit);
	}
}
