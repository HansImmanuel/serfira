package com.serfira.auth.application;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.serfira.auth.domain.LoginFailure;
import com.serfira.auth.infrastructure.AppUserRepository;
import com.serfira.auth.infrastructure.LoginFailureRepository;
import com.serfira.shared.clock.Clock;

/**
 * Records a failed login against the lockout counter of one account <b>from one client source</b> (T21b,
 * Addendum §3.1; per source since T47, ADR-022 D12 addendum).
 *
 * <p>This is a separate bean on purpose. {@code AuthService.login} answers every credential
 * failure with a 401, so a counter incremented inside a caller's transaction could be undone by
 * the rollback while the HTTP response still looked correct. Running the write in a
 * {@code REQUIRES_NEW} transaction commits the failure independently, and the separate bean
 * guarantees the call crosses a proxy so the propagation actually applies.
 *
 * <p>The account row is locked first ({@code SELECT ... FOR UPDATE}), so concurrent failures and successes
 * for the same account serialize: each committed failure increments the persisted counter exactly once,
 * threshold detection uses the current value, and creating the source's first row cannot race another
 * insert. Different accounts lock different rows and do not block each other.
 *
 * <p>Failures count in a window that opens at the first failure of a sequence; reaching the threshold inside
 * it locks the source until that window closes, and a failure after it has closed starts a new window (see
 * {@link LoginFailure#recordFailure}). The threshold and window are configuration, not constants, so a
 * deployment can tune them without a rebuild; the defaults are 5 attempts in one day.
 */
@Service
public class LoginAttemptRecorder {

	private static final Logger LOGGER = LoggerFactory.getLogger(LoginAttemptRecorder.class);

	private final AppUserRepository userRepository;
	private final LoginFailureRepository loginFailures;
	private final Clock clock;
	private final int maxAttempts;
	private final Duration window;

	public LoginAttemptRecorder(
			AppUserRepository userRepository,
			LoginFailureRepository loginFailures,
			Clock clock,
			@Value("${serfira.auth.lockout.max-attempts:5}") int maxAttempts,
			@Value("${serfira.auth.lockout.window:P1D}") Duration window) {
		if (maxAttempts < 1) {
			throw new IllegalArgumentException("serfira.auth.lockout.max-attempts must be at least 1");
		}
		if (window.isNegative() || window.isZero()) {
			throw new IllegalArgumentException("serfira.auth.lockout.window must be positive");
		}
		this.userRepository = userRepository;
		this.loginFailures = loginFailures;
		this.clock = clock;
		this.maxAttempts = maxAttempts;
		this.window = window;
	}

	/**
	 * Counts one failed password for the given user from the given source and locks that source out of the
	 * account when the threshold is reached inside the window. A row whose window has closed is restarted in
	 * place rather than deleted and re-inserted, under the same account row lock. Unknown user ids are ignored:
	 * there is no account to own a counter, and the caller answers the same 401 either way.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void recordFailure(UUID userId, String sourceKey) {
		OffsetDateTime now = clock.now();
		userRepository.findLockedById(userId).ifPresent(user -> {
			LoginFailure failure = loginFailures.findById(new LoginFailure.Key(userId, sourceKey))
					.orElseGet(() -> new LoginFailure(userId, sourceKey, now));
			boolean locked = failure.recordFailure(maxAttempts, window, now);
			loginFailures.save(failure);
			if (locked) {
				LOGGER.warn("Locked a source out of account {} after {} failed login attempts until {}",
						userId, failure.getFailedAttempts(), failure.getLockedUntil());
				return;
			}
			LOGGER.warn("Failed login attempt {} of {} for account {} from one source",
					failure.getFailedAttempts(), maxAttempts, userId);
		});
	}
}
