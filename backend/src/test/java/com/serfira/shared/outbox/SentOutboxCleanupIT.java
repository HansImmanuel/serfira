package com.serfira.shared.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.serfira.TestcontainersConfiguration;
import com.serfira.shared.clock.Clock;
import com.serfira.support.FixtureJdbc;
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
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * The sent-outbox cleanup job end to end against PostgreSQL.
 *
 * <p>The publisher marks delivered events {@code SENT} and never deletes them, so the table grew forever. The
 * job deletes {@code SENT} rows whose {@code sent_at} lies further in the past than the retention window, in
 * keyset pages, under its own lock, and records one {@code job_run} row per run. {@code PENDING} and
 * {@code FAILED} rows are never touched, however old, so nothing undelivered is lost.
 *
 * <p>The page size is forced to 2 so the cases also cross page boundaries; the retention window is seven days,
 * as in production. The cron is disabled, so the job is invoked through the locked entry point.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(properties = {
		"serfira.jobs.outbox-cleanup.batch-size=2",
		"serfira.jobs.outbox-cleanup.retention=P7D"})
class SentOutboxCleanupIT {

	private static final String JOB_NAME = "outbox-cleanup";

	@Autowired
	LockedSentOutboxCleanupJob job;

	@Autowired
	@FixtureJdbc
	JdbcTemplate jdbc;

	@Autowired
	DataSource dataSource;

	@Autowired
	Clock clock;

	private OffsetDateTime now;

	@BeforeEach
	void resetState() {
		truncateTables();
		now = clock.now();
	}

	@AfterEach
	void leaveCleanSharedDatabase() {
		truncateTables();
	}

	@Test
	void deletesSentRowsBeyondTheRetentionWindowAndNeverPendingOrFailedOnes() {
		// Five eligible rows: with a page size of 2 they span three pages.
		UUID sentLongAgo = seedEvent("SENT", now.minusDays(90), now.minusDays(90));
		UUID sentTenDaysAgo = seedEvent("SENT", now.minusDays(10), now.minusDays(10));
		UUID sentEightDaysAgo = seedEvent("SENT", now.minusDays(9), now.minusDays(8));
		UUID retriedThenSent = seedEvent("SENT", now.minusDays(30), now.minusDays(7).minusHours(1));
		UUID sentJustPastRetention = seedEvent("SENT", now.minusDays(8),
				now.minus(Duration.ofDays(7).plusMinutes(1)));
		// Created long ago but sent recently: retention counts from delivery, not creation.
		UUID createdLongAgoSentRecently = seedEvent("SENT", now.minusDays(40), now.minusDays(2));
		UUID sentWithinRetention = seedEvent("SENT", now.minusHours(1), now.minusHours(1));
		// Never delivered: kept however old.
		UUID oldPending = seedEvent("PENDING", now.minusDays(60), null);
		UUID oldFailed = seedEvent("FAILED", now.minusDays(60), null);

		job.run();

		assertThat(eventExists(sentLongAgo)).isFalse();
		assertThat(eventExists(sentTenDaysAgo)).isFalse();
		assertThat(eventExists(sentEightDaysAgo)).isFalse();
		assertThat(eventExists(retriedThenSent)).isFalse();
		assertThat(eventExists(sentJustPastRetention)).isFalse();
		assertThat(eventExists(createdLongAgoSentRecently)).isTrue();
		assertThat(eventExists(sentWithinRetention)).isTrue();
		assertThat(eventExists(oldPending)).isTrue();
		assertThat(eventExists(oldFailed)).isTrue();
	}

	@Test
	void writesOneCompletedJobRunWithTheDeletedCount() {
		seedEvent("SENT", now.minusDays(20), now.minusDays(20));
		seedEvent("SENT", now.minusDays(15), now.minusDays(15));
		seedEvent("SENT", now.minusDays(9), now.minusDays(9));
		seedEvent("SENT", now.minusDays(1), now.minusDays(1));
		seedEvent("FAILED", now.minusDays(30), null);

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

	/**
	 * An operator re-drives an event by setting it back to {@code PENDING}. A row another transaction holds is
	 * skipped rather than waited for, so the job never deletes an event that is being re-driven; if it is
	 * still {@code SENT} afterwards, the next run takes it.
	 */
	@Test
	void skipsASentRowThatAnotherTransactionHolds() throws Exception {
		UUID held = seedEvent("SENT", now.minusDays(20), now.minusDays(20));
		UUID free = seedEvent("SENT", now.minusDays(20), now.minusDays(20));

		try (Connection holder = dataSource.getConnection()) {
			holder.setAutoCommit(false);
			try (PreparedStatement lock = holder.prepareStatement(
					"update outbox_events set status = 'PENDING', retry_count = 0 where id = ?")) {
				lock.setObject(1, held);
				lock.executeUpdate();
			}

			job.run();

			assertThat(eventExists(free)).isFalse();
			holder.commit();
		}

		job.run();

		assertThat(eventExists(held)).isTrue();
		assertThat(jdbc.queryForObject("select status from outbox_events where id = ?", String.class, held))
				.isEqualTo("PENDING");
	}

	// --- helpers ---------------------------------------------------------------------------------------

	private UUID seedEvent(String status, OffsetDateTime createdAt, OffsetDateTime sentAt) {
		return jdbc.queryForObject("""
				insert into outbox_events
					(aggregate_type, aggregate_id, event_type, payload_json, status, sent_at, retry_count,
					 created_at, updated_at)
				values ('CONTRACT', ?, 'CONTRACT_ACTIVATED', '{}'::jsonb, ?, ?, 0, ?, ?)
				returning id""",
				UUID.class, UUID.randomUUID(), status, sentAt, createdAt, sentAt != null ? sentAt : createdAt);
	}

	private boolean eventExists(UUID id) {
		Long count = jdbc.queryForObject("select count(*) from outbox_events where id = ?", Long.class, id);
		return count != null && count > 0L;
	}

	private void truncateTables() {
		jdbc.execute("TRUNCATE TABLE outbox_events, job_run CASCADE");
	}
}
