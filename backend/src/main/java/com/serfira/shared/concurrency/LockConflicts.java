package com.serfira.shared.concurrency;

import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import org.springframework.dao.PessimisticLockingFailureException;

/**
 * Recognizes a row-lock conflict that a retry clears (task T45 review).
 *
 * <p>The payment void locks the contract row first (ADR-020 addendum), while settlement execution, write-off
 * and a closing payment may write credit or installment rows before they reach the contract. Two such
 * transactions can deadlock; PostgreSQL then aborts one of them with SQLSTATE {@code 40P01}. The victim's
 * work is rolled back whole, so retrying it is safe, and the retry sees the winner's committed state and ends
 * in the usual clean answer (200, or a 409 such as {@code PAYMENT_NOT_VOIDABLE}) instead of a 500.
 *
 * <p>Matches Spring's translation ({@link PessimisticLockingFailureException}, which covers
 * {@code CannotAcquireLockException} and {@code DeadlockLoserDataAccessException}), JPA's
 * {@link jakarta.persistence.PessimisticLockException}, and the raw driver SQLSTATE anywhere in the cause chain.
 */
public final class LockConflicts {

	/** PostgreSQL {@code deadlock_detected}. */
	static final String DEADLOCK_SQL_STATE = "40P01";

	private LockConflicts() {
	}

	/** Whether {@code failure}, or any cause of it, is a deadlock or a pessimistic-lock failure. */
	public static boolean isLockConflict(Throwable failure) {
		Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
			if (cause instanceof PessimisticLockingFailureException
					|| cause instanceof jakarta.persistence.PessimisticLockException) {
				return true;
			}
			if (cause instanceof SQLException sqlException && DEADLOCK_SQL_STATE.equals(sqlException.getSQLState())) {
				return true;
			}
		}
		return false;
	}
}
