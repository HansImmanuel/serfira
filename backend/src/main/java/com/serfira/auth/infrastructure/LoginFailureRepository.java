package com.serfira.auth.infrastructure;

import org.springframework.data.jpa.repository.JpaRepository;

import com.serfira.auth.domain.LoginFailure;

/**
 * JPA repository for {@link LoginFailure} (T47).
 *
 * <p>It takes no locks of its own. Every write runs while the caller holds the owning {@code app_user} row
 * lock ({@link AppUserRepository#findLockedById}), which serializes failures and successes for an account
 * across all its sources, so a read-then-insert of a missing row cannot race another one.
 */
public interface LoginFailureRepository extends JpaRepository<LoginFailure, LoginFailure.Key> {
}
