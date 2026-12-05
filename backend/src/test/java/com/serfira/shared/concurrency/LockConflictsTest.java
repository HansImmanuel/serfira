package com.serfira.shared.concurrency;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A PostgreSQL deadlock (40P01) between two writers that lock the same rows in different orders is a race,
 * not a business error: the victim's transaction is rolled back whole, and a retry sees the winner's committed
 * state (task T45 review). {@link LockConflicts} recognizes it in any of the shapes Spring, Hibernate or the
 * driver hand back.
 */
class LockConflictsTest {

	@Test
	void aDeadlockSqlStateAnywhereInTheCauseChainIsALockConflict() {
		Throwable deadlock = new RuntimeException("wrapped",
				new SQLException("ERROR: deadlock detected", "40P01"));

		assertThat(LockConflicts.isLockConflict(deadlock)).isTrue();
	}

	@Test
	void springsPessimisticLockTranslationIsALockConflict() {
		assertThat(LockConflicts.isLockConflict(new CannotAcquireLockException("could not execute statement")))
				.isTrue();
	}

	@Test
	void aUniqueViolationIsNotALockConflict() {
		Throwable unique = new DataIntegrityViolationException("dup",
				new SQLException("ERROR: duplicate key value", "23505"));

		assertThat(LockConflicts.isLockConflict(unique)).isFalse();
	}

	@Test
	void nullAndUnrelatedFailuresAreNotLockConflicts() {
		assertThat(LockConflicts.isLockConflict(null)).isFalse();
		assertThat(LockConflicts.isLockConflict(new IllegalStateException("bad state"))).isFalse();
	}
}
