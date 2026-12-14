package com.serfira.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.serfira.TestcontainersConfiguration;
import com.serfira.auth.application.LockedRefreshTokenCleanupJob;
import com.serfira.auth.application.LoginRequest;
import com.serfira.auth.application.RefreshTokenRequest;
import com.serfira.shared.clock.FixedClock;
import com.serfira.shared.security.AppRole;
import com.serfira.support.FixtureJdbc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The refresh-token cleanup job end to end against PostgreSQL.
 *
 * <p>Every refresh inserts a row and rotated, logged-out or expired rows were never removed, so the table
 * grew without bound. The job deletes rows whose expiry lies further in the past than the retention
 * window, in keyset pages, under its own lock, and records one {@code job_run} row per run. A token that
 * is still within its lifetime is never touched, so a client keeps refreshing across a run.
 *
 * <p>The page size is forced to 2 so every case also crosses page boundaries; the retention window is one
 * day, as in production. The cron is disabled, so the job is invoked through the locked entry point.
 */
@Import({TestcontainersConfiguration.class, AuthClockTestConfiguration.class})
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
		"serfira.jobs.refresh-token-cleanup.batch-size=2",
		"serfira.jobs.refresh-token-cleanup.retention=P1D"})
class RefreshTokenCleanupIT {

	private static final UUID SYSTEM_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
	private static final String JOB_NAME = "refresh-token-cleanup";
	private static final String USERNAME = "token-cleanup-it-admin";
	private static final String PASSWORD = "Admin123!";

	@Autowired
	LockedRefreshTokenCleanupJob job;

	@Autowired
	MockMvc mockMvc;

	@Autowired
	@FixtureJdbc
	JdbcTemplate jdbc;

	@Autowired
	ObjectMapper objectMapper;

	@Autowired
	PasswordEncoder passwordEncoder;

	@Autowired
	FixedClock clock;

	private OffsetDateTime now;
	private UUID userId;

	@BeforeEach
	void resetState() {
		truncateTables();
		jdbc.update("delete from app_user where id <> ?", SYSTEM_USER_ID);
		now = clock.now();
		userId = jdbc.queryForObject("""
				insert into app_user (username, password_hash, full_name, role, is_active, created_at, updated_at)
					values (?, ?, 'Token Cleanup IT', ?, TRUE, ?, ?)
					returning id""",
				UUID.class, USERNAME, passwordEncoder.encode(PASSWORD), AppRole.ADMIN_OPERASIONAL.name(), now, now);
	}

	@AfterEach
	void leaveCleanSharedDatabase() {
		truncateTables();
	}

	@Test
	void deletesTokensExpiredBeyondTheRetentionWindowAndKeepsTheRest() {
		// Five rows past expiry + retention, revoked or not: with a page size of 2 they span three pages.
		UUID expiredLongAgo = seedToken(now.minusDays(30), null, null);
		UUID expiredThreeDaysAgo = seedToken(now.minusDays(3), null, null);
		UUID rotatedAndExpired = seedToken(now.minusDays(2), now.minusDays(9), null);
		UUID loggedOutAndExpired = seedToken(now.minusDays(1).minusSeconds(1), now.minusDays(2), null);
		UUID expiredJustPastRetention = seedToken(now.minus(Duration.ofDays(1).plusMinutes(1)), null, null);
		// Expired, but still inside the one-day retention window.
		UUID expiredWithinRetention = seedToken(now.minusHours(1), null, null);
		// Revoked but not yet expired: kept until its expiry so a replay is still recognised.
		UUID revokedNotExpired = seedToken(now.plusDays(5), now.minusDays(2), null);
		UUID live = seedToken(now.plusDays(7), null, null);

		job.run();

		assertThat(tokenExists(expiredLongAgo)).isFalse();
		assertThat(tokenExists(expiredThreeDaysAgo)).isFalse();
		assertThat(tokenExists(rotatedAndExpired)).isFalse();
		assertThat(tokenExists(loggedOutAndExpired)).isFalse();
		assertThat(tokenExists(expiredJustPastRetention)).isFalse();
		assertThat(tokenExists(expiredWithinRetention)).isTrue();
		assertThat(tokenExists(revokedNotExpired)).isTrue();
		assertThat(tokenExists(live)).isTrue();
	}

	@Test
	void writesOneCompletedJobRunWithTheDeletedCount() {
		seedToken(now.minusDays(4), null, null);
		seedToken(now.minusDays(3), now.minusDays(8), null);
		seedToken(now.minusDays(2), null, null);
		seedToken(now.plusDays(1), null, null);

		job.run();

		assertThat(jdbc.queryForObject("select count(*) from job_run where job_name = ?", Long.class, JOB_NAME))
				.isEqualTo(1L);
		assertThat(jdbc.queryForObject("""
				select count(*) from job_run
				where job_name = ? and status = 'COMPLETED'
					and records_processed = 3 and records_failed = 0 and finished_at is not null
				""", Long.class, JOB_NAME)).isEqualTo(1L);
		assertThat(jdbc.queryForObject("select business_date from job_run where job_name = ?", LocalDate.class,
				JOB_NAME)).isEqualTo(clock.today());
	}

	@Test
	void aLiveRefreshTokenStillRefreshesAfterARun() throws Exception {
		String refreshToken = login();
		seedToken(now.minusDays(10), now.minusDays(17), null);
		seedToken(now.minusDays(9), null, null);
		seedToken(now.minusDays(8), null, null);

		job.run();

		MvcResult refreshed = refresh(refreshToken);
		assertThat(refreshed.getResponse().getStatus())
				.as("refresh body: %s", refreshed.getResponse().getContentAsString())
				.isEqualTo(200);
	}

	/**
	 * A rotated row points at its replacement through {@code replaced_by_id}. A replacement normally
	 * expires after the row it replaced, but not when the token lifetime has been shortened in between: then
	 * the replacement is due for deletion while the row pointing at it is still kept. The delete must not
	 * fail on that reference; the surviving row simply loses the link.
	 */
	@Test
	void deletesAnExpiredReplacementThatALongerLivedRotatedRowStillPointsAt() {
		UUID replacement = seedToken(now.minusDays(3), null, null);
		UUID rotated = seedToken(now.plusDays(2), now.minusDays(4), replacement);

		job.run();

		assertThat(tokenExists(replacement)).isFalse();
		assertThat(tokenExists(rotated)).isTrue();
		assertThat(jdbc.queryForObject("select replaced_by_id from refresh_token where id = ?", UUID.class,
				rotated)).isNull();
		assertThat(jdbc.queryForObject("select status from job_run where job_name = ?", String.class, JOB_NAME))
				.isEqualTo("COMPLETED");
	}

	// --- helpers ---------------------------------------------------------------------------------------

	private UUID seedToken(OffsetDateTime expiresAt, OffsetDateTime revokedAt, UUID replacedById) {
		return jdbc.queryForObject("""
				insert into refresh_token
					(user_id, token_hash, expires_at, revoked_at, replaced_by_id,
					 created_at, created_by, updated_at, updated_by)
				values (?, ?, ?, ?, ?, ?, ?, ?, ?)
				returning id""",
				UUID.class, userId, sha256Hex(UUID.randomUUID().toString()), expiresAt, revokedAt, replacedById,
				now, userId, now, userId);
	}

	private boolean tokenExists(UUID id) {
		Long count = jdbc.queryForObject("select count(*) from refresh_token where id = ?", Long.class, id);
		return count != null && count > 0L;
	}

	private String login() throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(new LoginRequest(USERNAME, PASSWORD))))
				.andReturn();
		assertThat(result.getResponse().getStatus())
				.as("login body: %s", result.getResponse().getContentAsString())
				.isEqualTo(200);
		JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString()).get("data");
		return data.get("refresh_token").asString();
	}

	private MvcResult refresh(String refreshToken) throws Exception {
		return mockMvc.perform(post("/api/v1/auth/refresh")
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(new RefreshTokenRequest(refreshToken))))
				.andReturn();
	}

	private static String sha256Hex(String input) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private void truncateTables() {
		jdbc.execute("TRUNCATE TABLE refresh_token, job_run, login_failure CASCADE");
	}
}
