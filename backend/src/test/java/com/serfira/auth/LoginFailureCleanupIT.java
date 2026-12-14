package com.serfira.auth;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

import javax.sql.DataSource;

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
import com.serfira.auth.application.LockedLoginFailureCleanupJob;
import com.serfira.auth.application.LoginRequest;
import com.serfira.shared.clock.FixedClock;
import com.serfira.shared.security.AppRole;
import com.serfira.support.FixtureJdbc;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The login-failure cleanup job end to end against PostgreSQL.
 *
 * <p>A source's failures count only inside the window that opens at its first failure ({@code created_at}),
 * and any lock ends when that window closes. A login restarts an expired row when its source returns, but
 * the rows of sources that never return would stay forever. The job deletes a row once its window has closed
 * and it carries no lock still in force; a row inside its window or inside an active lock is never touched,
 * so the lockout keeps working.
 *
 * <p>The page size is forced to 2 so the cases also cross page boundaries; the window is the lockout window,
 * one day as in production. The cron is disabled, so the job is invoked through the locked entry point.
 */
@Import({TestcontainersConfiguration.class, AuthClockTestConfiguration.class})
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
		"serfira.jobs.login-failure-cleanup.batch-size=2",
		"serfira.auth.lockout.window=P1D"})
class LoginFailureCleanupIT {

	private static final UUID SYSTEM_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
	private static final String JOB_NAME = "login-failure-cleanup";
	private static final String USERNAME = "login-failure-cleanup-it-admin";
	private static final String OTHER_USERNAME = "login-failure-cleanup-it-other";
	private static final String PASSWORD = "Admin123!";
	/** The source every MockMvc request comes from. */
	private static final String MOCK_MVC_SOURCE = "127.0.0.1";
	private static final Duration WINDOW = Duration.ofDays(1);

	@Autowired
	LockedLoginFailureCleanupJob job;

	@Autowired
	MockMvc mockMvc;

	@Autowired
	@FixtureJdbc
	JdbcTemplate jdbc;

	@Autowired
	DataSource dataSource;

	@Autowired
	ObjectMapper objectMapper;

	@Autowired
	PasswordEncoder passwordEncoder;

	@Autowired
	FixedClock clock;

	private OffsetDateTime now;
	private UUID userId;
	private UUID otherUserId;

	@BeforeEach
	void resetState() {
		truncateTables();
		jdbc.update("delete from app_user where id <> ?", SYSTEM_USER_ID);
		now = clock.now();
		userId = seedUser(USERNAME);
		otherUserId = seedUser(OTHER_USERNAME);
	}

	@AfterEach
	void leaveCleanSharedDatabase() {
		truncateTables();
	}

	@Test
	void deletesRowsWhoseWindowHasClosedAndKeepsTheRest() {
		// Six expired rows: with a page size of 2 they span three pages.
		seedFailure(userId, "10.0.0.1", 3, null, now.minusDays(30));
		seedFailure(userId, "10.0.0.2", 4, null, now.minus(WINDOW).minusSeconds(1));
		// The window closes at the exact instant created_at + window.
		seedFailure(userId, "10.0.0.3", 2, null, now.minus(WINDOW));
		seedFailure(otherUserId, "10.0.0.4", 5, now.minusDays(1), now.minusDays(2));
		seedFailure(otherUserId, "10.0.0.5", 5, now.minusMinutes(1), now.minus(WINDOW).minusMinutes(1));
		// The last failure is recent, but it landed late in a window that has since closed.
		seedFailure(userId, "10.0.0.6", 4, null, now.minus(WINDOW).minusSeconds(1), now.minusHours(1));
		// Still counting: the window opened an hour ago, or closes a minute from now.
		seedFailure(userId, "10.0.1.1", 4, null, now.minusHours(1));
		seedFailure(userId, "10.0.1.2", 1, null, now.minus(WINDOW).plusMinutes(1));
		// An active lock inside its window.
		seedFailure(otherUserId, "10.0.1.3", 5, now.plusHours(22), now.minusHours(2));
		// A lock written under a longer window than the one configured now: still in force, so it stays.
		seedFailure(otherUserId, "10.0.1.4", 5, now.plusHours(2), now.minusDays(3));

		job.run();

		assertThat(failureExists(userId, "10.0.0.1")).isFalse();
		assertThat(failureExists(userId, "10.0.0.2")).isFalse();
		assertThat(failureExists(userId, "10.0.0.3")).isFalse();
		assertThat(failureExists(otherUserId, "10.0.0.4")).isFalse();
		assertThat(failureExists(otherUserId, "10.0.0.5")).isFalse();
		assertThat(failureExists(userId, "10.0.0.6")).isFalse();
		assertThat(failureExists(userId, "10.0.1.1")).isTrue();
		assertThat(failureExists(userId, "10.0.1.2")).isTrue();
		assertThat(failureExists(otherUserId, "10.0.1.3")).isTrue();
		assertThat(failureExists(otherUserId, "10.0.1.4")).isTrue();
	}

	@Test
	void writesOneCompletedJobRunWithTheDeletedCount() {
		seedFailure(userId, "10.0.0.1", 2, null, now.minusDays(4));
		seedFailure(userId, "10.0.0.2", 5, now.minusDays(3), now.minusDays(4));
		seedFailure(otherUserId, "10.0.0.3", 1, null, now.minusDays(2));
		seedFailure(otherUserId, "10.0.0.4", 1, null, now.minusMinutes(5));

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
	void aSourceLockedOutBeforeARunIsStillLockedOutAfterIt() throws Exception {
		seedFailure(userId, MOCK_MVC_SOURCE, 5, now.plusMinutes(10), now.minus(WINDOW).plusMinutes(10));
		seedFailure(userId, "10.0.0.9", 3, null, now.minusDays(5));

		job.run();

		MvcResult result = login(USERNAME, PASSWORD);
		assertThat(result.getResponse().getStatus())
				.as("login body: %s", result.getResponse().getContentAsString())
				.isEqualTo(423);
		assertThat(failureExists(userId, "10.0.0.9")).isFalse();
	}

	/**
	 * Logins serialize their lockout writes on the {@code app_user} row. The job takes the same lock before it
	 * deletes, and skips an account another transaction holds, so it never deletes a row a login is about to
	 * update. The skipped row is picked up by a later run.
	 */
	@Test
	void skipsTheRowsOfAnAccountWhoseLockAnotherTransactionHolds() throws Exception {
		seedFailure(userId, "10.0.0.1", 3, null, now.minusDays(5));
		seedFailure(otherUserId, "10.0.0.2", 3, null, now.minusDays(5));

		try (Connection holder = dataSource.getConnection()) {
			holder.setAutoCommit(false);
			try (PreparedStatement lock = holder.prepareStatement("select id from app_user where id = ? for update")) {
				lock.setObject(1, userId);
				lock.executeQuery().close();
			}

			job.run();

			assertThat(failureExists(userId, "10.0.0.1")).isTrue();
			assertThat(failureExists(otherUserId, "10.0.0.2")).isFalse();
			holder.rollback();
		}

		job.run();

		assertThat(failureExists(userId, "10.0.0.1")).isFalse();
	}

	// --- helpers ---------------------------------------------------------------------------------------

	private UUID seedUser(String username) {
		return jdbc.queryForObject("""
				insert into app_user (username, password_hash, full_name, role, is_active, created_at, updated_at)
					values (?, ?, 'Login Failure Cleanup IT', ?, TRUE, ?, ?)
					returning id""",
				UUID.class, username, passwordEncoder.encode(PASSWORD), AppRole.ADMIN_OPERASIONAL.name(), now, now);
	}

	private void seedFailure(UUID user, String sourceKey, int failedAttempts, OffsetDateTime lockedUntil,
			OffsetDateTime createdAt) {
		seedFailure(user, sourceKey, failedAttempts, lockedUntil, createdAt, createdAt);
	}

	private void seedFailure(UUID user, String sourceKey, int failedAttempts, OffsetDateTime lockedUntil,
			OffsetDateTime createdAt, OffsetDateTime updatedAt) {
		jdbc.update("""
				insert into login_failure (user_id, source_key, failed_attempts, locked_until, created_at, updated_at)
				values (?, ?, ?, ?, ?, ?)""",
				user, sourceKey, failedAttempts, lockedUntil, createdAt, updatedAt);
	}

	private boolean failureExists(UUID user, String sourceKey) {
		Long count = jdbc.queryForObject("select count(*) from login_failure where user_id = ? and source_key = ?",
				Long.class, user, sourceKey);
		return count != null && count > 0L;
	}

	private MvcResult login(String username, String password) throws Exception {
		return mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(new LoginRequest(username, password))))
				.andReturn();
	}

	private void truncateTables() {
		jdbc.execute("TRUNCATE TABLE login_failure, refresh_token, job_run CASCADE");
	}
}
