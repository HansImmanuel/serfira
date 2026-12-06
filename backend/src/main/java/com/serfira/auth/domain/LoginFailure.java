package com.serfira.auth.domain;

import java.io.Serializable;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

/**
 * Brute-force lockout state for one account <b>from one client source</b> ({@code login_failure}, V27; T21b
 * lockout rule, keyed per source since T47, ADR-022 D12 addendum).
 *
 * <p>A source's failed passwords are counted here, and reaching the configured threshold locks that source
 * out of the account until a fixed window passes. Another source is unaffected, so an anonymous caller who
 * knows a username cannot keep its owner out. A row exists only once a source has failed; a successful login
 * from that source deletes it.
 *
 * <p>The counter arithmetic lives here rather than in a service so the rule is unit-testable without Spring
 * or a database.
 */
@Entity
@Table(name = "login_failure")
@IdClass(LoginFailure.Key.class)
public class LoginFailure {

	/** Longest {@code source_key} the column stores. */
	public static final int MAX_SOURCE_LENGTH = 64;

	@Id
	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	@Id
	@Column(name = "source_key", nullable = false, updatable = false, length = MAX_SOURCE_LENGTH)
	private String sourceKey;

	@Column(name = "failed_attempts", nullable = false)
	private int failedAttempts;

	@Column(name = "locked_until")
	private OffsetDateTime lockedUntil;

	@Column(name = "updated_at", nullable = false)
	private OffsetDateTime updatedAt;

	protected LoginFailure() {
		// JPA
	}

	/** A source with no failures yet against the account. */
	public LoginFailure(UUID userId, String sourceKey, OffsetDateTime now) {
		this.userId = Objects.requireNonNull(userId, "userId");
		this.sourceKey = Objects.requireNonNull(sourceKey, "sourceKey");
		if (sourceKey.isEmpty() || sourceKey.length() > MAX_SOURCE_LENGTH) {
			throw new IllegalArgumentException("sourceKey must be 1.." + MAX_SOURCE_LENGTH + " characters");
		}
		this.updatedAt = Objects.requireNonNull(now, "now");
	}

	public UUID getUserId() {
		return userId;
	}

	public String getSourceKey() {
		return sourceKey;
	}

	public int getFailedAttempts() {
		return failedAttempts;
	}

	public OffsetDateTime getLockedUntil() {
		return lockedUntil;
	}

	public OffsetDateTime getUpdatedAt() {
		return updatedAt;
	}

	/**
	 * Whether the lockout window is still in force. A lock that has elapsed does not count: the source may
	 * try again without a write, so an abandoned lock never needs cleanup.
	 */
	public boolean isLockedAt(OffsetDateTime now) {
		return lockedUntil != null && now.isBefore(lockedUntil);
	}

	/**
	 * Counts one failed password and locks the source out of the account when the threshold is reached.
	 *
	 * <p>The window is measured from the failure that crosses the threshold, not from the first failure, so
	 * a slow trickle of attempts cannot keep the source locked indefinitely.
	 *
	 * <p>An elapsed lock is cleared before the new failure is counted: otherwise the next wrong password
	 * would resume at the threshold and immediately lock again. A lock that is still in force is left
	 * untouched and this failure is not counted: an in-flight request can reach this method after another
	 * request established the lock, and letting it extend {@code locked_until} would let a burst keep the
	 * lock in force indefinitely.
	 *
	 * @return whether the source is now locked out of the account
	 */
	public boolean recordFailure(int maxAttempts, Duration lockWindow, OffsetDateTime now) {
		Objects.requireNonNull(now, "now");
		if (maxAttempts < 1) {
			throw new IllegalArgumentException("maxAttempts must be at least 1");
		}
		if (isLockedAt(now)) {
			return true;
		}
		if (lockedUntil != null) {
			// The previous window has elapsed: this failure starts a fresh sequence.
			failedAttempts = 0;
			lockedUntil = null;
		}
		failedAttempts++;
		updatedAt = now;
		if (failedAttempts < maxAttempts) {
			return false;
		}
		lockedUntil = now.plus(Objects.requireNonNull(lockWindow, "lockWindow"));
		return true;
	}

	/** The composite primary key {@code (user_id, source_key)}. */
	public static final class Key implements Serializable {

		private static final long serialVersionUID = 1L;

		private UUID userId;
		private String sourceKey;

		protected Key() {
			// JPA
		}

		public Key(UUID userId, String sourceKey) {
			this.userId = Objects.requireNonNull(userId, "userId");
			this.sourceKey = Objects.requireNonNull(sourceKey, "sourceKey");
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof Key key && Objects.equals(userId, key.userId)
					&& Objects.equals(sourceKey, key.sourceKey);
		}

		@Override
		public int hashCode() {
			return Objects.hash(userId, sourceKey);
		}
	}
}
