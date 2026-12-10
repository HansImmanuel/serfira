package com.serfira.auth.infrastructure;

import java.time.OffsetDateTime;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.serfira.auth.domain.LoginFailure;

/**
 * JPA repository for {@link LoginFailure} (T47).
 *
 * <p>It takes no locks of its own. Every write runs while the caller holds the owning {@code app_user} row
 * lock ({@link AppUserRepository#findLockedById}), which serializes failures and successes for an account
 * across all its sources, so a read-then-insert of a missing row cannot race another one.
 */
public interface LoginFailureRepository extends JpaRepository<LoginFailure, LoginFailure.Key> {

	/**
	 * Deletes up to {@code limit} stale rows, oldest failure first, and returns how many were deleted. Used by
	 * the cleanup job, one page per transaction.
	 *
	 * <p>A row is stale when its last counted failure and the end of any lock it carries both lie before
	 * {@code cutoff}. A row inside an active lock, or with a failure counted since the cutoff, is kept.
	 *
	 * <p>Logins write these rows while holding the owning {@code app_user} row lock, so the page locks the
	 * same {@code app_user} rows first and skips any that a login holds: the delete can never remove a row
	 * that a login has just read and is about to update. The staleness test is repeated on the outer
	 * {@code DELETE} so that a row a login updated and committed after this statement began is re-checked
	 * against its new values and kept.
	 */
	@Modifying
	@Query(value = """
			DELETE FROM login_failure
			WHERE updated_at < :cutoff
				AND (locked_until IS NULL OR locked_until < :cutoff)
				AND (user_id, source_key) IN (
					SELECT f.user_id, f.source_key
					FROM login_failure f
					JOIN app_user u ON u.id = f.user_id
					WHERE f.updated_at < :cutoff
						AND (f.locked_until IS NULL OR f.locked_until < :cutoff)
					ORDER BY f.updated_at, f.user_id, f.source_key
					LIMIT :limit
					FOR UPDATE OF u SKIP LOCKED
				)
			""", nativeQuery = true)
	int deleteStaleBatch(@Param("cutoff") OffsetDateTime cutoff, @Param("limit") int limit);
}
