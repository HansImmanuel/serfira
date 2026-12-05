package com.serfira.auth.domain;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import com.serfira.shared.security.AppRole;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AppUser} login bookkeeping. The lockout arithmetic moved to {@link LoginFailure} in T47, where it is
 * keyed per account and client source; see {@code LoginFailureTest}.
 */
class AppUserTest {

	private static final OffsetDateTime NOW =
			OffsetDateTime.of(2026, 11, 16, 9, 0, 0, 0, ZoneOffset.ofHours(7));

	private final AppUser user = new AppUser(
			"lockout-user", "$argon2id$v=19$m=16384,t=2,p=1$c2FsdA$aGFzaA", "Lockout User",
			AppRole.FINANCE, true, NOW);

	@Test
	void successfulLoginRecordsTheLastLoginTime() {
		user.recordSuccessfulLogin(NOW.plusMinutes(1));

		assertThat(user.getLastLoginAt()).isEqualTo(NOW.plusMinutes(1));
		assertThat(user.getUpdatedAt()).isEqualTo(NOW.plusMinutes(1));
	}
}
