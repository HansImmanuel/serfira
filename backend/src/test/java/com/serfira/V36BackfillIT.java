package com.serfira;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * V36 creates the contract lifecycle history and backfills it from what the database holds: the activation
 * journal entry (falling back to the row's creation time when there is none), and the current close or
 * termination. A settlement close names its settlement; a MATURITY close, whose cause is recorded nowhere, is
 * {@code UNRECORDED}. After V36 a status change commits only with a matching last event.
 *
 * <p>Fixture: raw SQL at schema V35, one transaction so the deferred accounting triggers see a coherent state.
 */
@Testcontainers
class V36BackfillIT {

	private static final DockerImageName POSTGRES = DockerImageName.parse("postgres:16");
	private static final UUID SYSTEM_USER = UUID.fromString("00000000-0000-0000-0000-000000000001");
	private static final OffsetDateTime ACTIVATION_POSTED = OffsetDateTime.parse("2026-01-31T10:00:00+07:00");
	private static final OffsetDateTime CREATED = OffsetDateTime.parse("2026-01-20T09:00:00+07:00");
	private static final OffsetDateTime CLOSED = OffsetDateTime.parse("2026-06-01T11:00:00+07:00");
	private static final OffsetDateTime EXECUTED = OffsetDateTime.parse("2026-05-15T14:00:00+07:00");

	@Test
	void everyNonDraftContractIsBackfilledFromItsActivationJournalAndCurrentClose() {
		try (PostgreSQLContainer postgres = new PostgreSQLContainer(POSTGRES)) {
			postgres.start();
			migrate(postgres, "35");
			JdbcTemplate jdbc = jdbc(postgres);
			Seed seed = seed(jdbc);

			migrate(postgres, null);

			assertThat(events(jdbc, seed.draft())).isEmpty();
			assertThat(events(jdbc, seed.active())).containsExactly(
					List.of(1, "ACTIVATED", "-", "ACTIVATION", "-", ACTIVATION_POSTED.toInstant()));
			assertThat(events(jdbc, seed.matured())).containsExactly(
					List.of(1, "ACTIVATED", "-", "ACTIVATION", "-", CREATED.toInstant()),
					List.of(2, "CLOSED", "MATURITY", "UNRECORDED", "-", CLOSED.toInstant()));
			assertThat(events(jdbc, seed.settled())).containsExactly(
					List.of(1, "ACTIVATED", "-", "ACTIVATION", "-", CREATED.toInstant()),
					List.of(2, "CLOSED", "SETTLEMENT", "SETTLEMENT", seed.settlementId().toString(),
							CLOSED.toInstant()));
			assertThat(events(jdbc, seed.terminated())).containsExactly(
					List.of(1, "ACTIVATED", "-", "ACTIVATION", "-", CREATED.toInstant()),
					List.of(2, "TERMINATED", "-", "WRITE_OFF", "-", CLOSED.toInstant()));
		}
	}

	@Test
	void afterTheMigrationAStatusChangeCommitsOnlyWithAMatchingLastEvent() {
		try (PostgreSQLContainer postgres = new PostgreSQLContainer(POSTGRES)) {
			postgres.start();
			migrate(postgres, "35");
			JdbcTemplate jdbc = jdbc(postgres);
			Seed seed = seed(jdbc);
			migrate(postgres, null);

			Throwable withoutEvent = catchThrowable(() -> jdbc.update("""
					update contract set status = 'CLOSED', closed_at = clock_timestamp(), closed_reason = 'MATURITY'
					where id = ?""", seed.active()));
			assertThat(withoutEvent).hasStackTraceContaining("its last lifecycle event is ACTIVATED");
			assertThat(jdbc.queryForObject("select status from contract where id = ?", String.class, seed.active()))
					.isEqualTo("ACTIVE");

			// A close whose event names another reason is rejected too.
			appendClose(jdbc, seed.active(), "SETTLEMENT");
			Throwable wrongReason = catchThrowable(() -> jdbc.update("""
					update contract set status = 'CLOSED', closed_at = clock_timestamp(), closed_reason = 'MATURITY'
					where id = ?""", seed.active()));
			assertThat(wrongReason).hasStackTraceContaining("lifecycle event");

			jdbc.update("""
					update contract set status = 'CLOSED', closed_at = clock_timestamp(), closed_reason = 'SETTLEMENT'
					where id = ?""", seed.active());
			assertThat(jdbc.queryForObject("select status from contract where id = ?", String.class, seed.active()))
					.isEqualTo("CLOSED");

			Throwable updated = catchThrowable(() -> jdbc.update(
					"update contract_lifecycle_event set recorded_at = clock_timestamp() where contract_id = ?",
					seed.active()));
			assertThat(updated).hasStackTraceContaining("immutable table");
		}
	}

	private record Seed(UUID draft, UUID active, UUID matured, UUID settled, UUID terminated, UUID settlementId) {
	}

	private static Seed seed(JdbcTemplate jdbc) {
		TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
		return tx.execute(status -> {
			UUID customerId = jdbc.queryForObject("""
					insert into customer (full_name, nik, nik_hash, phone, phone_lookup, created_at, updated_at)
						values ('V36 Customer', 'v36-nik-cipher', repeat('a', 64), 'v36-phone-cipher', repeat('b', 64),
							clock_timestamp(), clock_timestamp())
						returning id""", UUID.class);
			UUID draft = contract(jdbc, customerId, 1, "DRAFT", null, null);
			UUID active = contract(jdbc, customerId, 2, "ACTIVE", null, null);
			UUID matured = contract(jdbc, customerId, 3, "CLOSED", "MATURITY", null);
			UUID settled = contract(jdbc, customerId, 4, "CLOSED", "SETTLEMENT", null);
			UUID terminated = contract(jdbc, customerId, 5, "TERMINATED", null, "uncollectible");

			UUID entryId = jdbc.queryForObject("""
					insert into journal_entry (entry_date, ref_type, ref_id, description, posted_at, created_at)
						values (?, 'CONTRACT_ACTIVATION', ?, 'Disbursement', ?, ?)
						returning id""", UUID.class, ACTIVATION_POSTED, active, ACTIVATION_POSTED, ACTIVATION_POSTED);
			journalLine(jdbc, entryId, active, "PIUTANG_POKOK", "900000.00", "0");
			journalLine(jdbc, entryId, active, "KAS", "0", "900000.00");

			UUID quoteId = jdbc.queryForObject("""
					insert into settlement_quote (quote_no, contract_id, quoted_at, valid_until, contract_version,
						outstanding_principal, unpaid_billed_interest, accrued_interest, penalty_outstanding,
						rebate_amount, admin_fee, available_credit, gross_amount, cash_due, status,
						created_at, updated_at)
						values ('SQ-V36-0001', ?, ?, ?, 0, 900000.00, 0, 0, 0, 0, 0, 0, 900000.00, 900000.00,
							'EXECUTED', ?, ?)
						returning id""", UUID.class, settled, EXECUTED, EXECUTED, EXECUTED, EXECUTED);
			UUID settlementId = jdbc.queryForObject("""
					insert into settlement (settlement_no, contract_id, quote_id, cash_received, rebate_amount,
						admin_fee, executed_at, idempotency_key, created_at, updated_at)
						values ('ST-V36-0001', ?, ?, 900000.00, 0, 0, ?, 'v36-settle', ?, ?)
						returning id""", UUID.class, settled, quoteId, EXECUTED, EXECUTED, EXECUTED);
			return new Seed(draft, active, matured, settled, terminated, settlementId);
		});
	}

	private static UUID contract(JdbcTemplate jdbc, UUID customerId, int no, String status, String closedReason,
			String writeOffReason) {
		UUID assetId = jdbc.queryForObject("""
				insert into asset (asset_type, brand, model, created_at, updated_at)
					values ('MOTORCYCLE', 'Honda', 'Beat', clock_timestamp(), clock_timestamp())
					returning id""", UUID.class);
		boolean live = !"DRAFT".equals(status);
		boolean ended = "CLOSED".equals(status) || "TERMINATED".equals(status);
		return jdbc.queryForObject("""
				insert into contract (contract_no, customer_id, asset_id, asset_price, principal, down_payment,
					tenor_months, interest_scheme, interest_rate, grace_period_days, penalty_rate_daily, status,
					start_date, closed_at, closed_reason, write_off_reason, write_off_recorded_by,
					created_at, updated_at)
					values (?, ?, ?, 1000000.00, 900000.00, 100000.00, 12, 'FLAT', 0.0150, 3, 0.0010, ?,
						?, ?, ?, ?, ?, ?, ?)
					returning id""", UUID.class, "MF-V36-000" + no, customerId, assetId, status,
				live ? java.sql.Date.valueOf("2026-01-31") : null, ended ? CLOSED : null, closedReason,
				writeOffReason, writeOffReason == null ? null : SYSTEM_USER, CREATED, CREATED);
	}

	private static void journalLine(JdbcTemplate jdbc, UUID entryId, UUID contractId, String account, String debit,
			String credit) {
		jdbc.update("""
				insert into journal_line (journal_entry_id, entry_date, account_code, debit, credit, contract_id,
					created_at)
					values (?, ?, ?, ?::numeric, ?::numeric, ?, ?)""", entryId, ACTIVATION_POSTED, account, debit,
				credit, contractId, ACTIVATION_POSTED);
	}

	private static void appendClose(JdbcTemplate jdbc, UUID contractId, String closedReason) {
		jdbc.update("""
				insert into contract_lifecycle_event
					(contract_id, sequence_no, event_type, closed_reason, cause_type, recorded_at, created_at)
				select ?, max(sequence_no) + 1, 'CLOSED', ?, 'UNRECORDED', clock_timestamp(), clock_timestamp()
				from contract_lifecycle_event where contract_id = ?""", contractId, closedReason, contractId);
	}

	/** Each event as {@code [sequence, type, reason, cause, cause id, recorded instant]}, oldest first. */
	private static List<List<Object>> events(JdbcTemplate jdbc, UUID contractId) {
		List<Map<String, Object>> rows = jdbc.queryForList("""
				select sequence_no, event_type, coalesce(closed_reason, '-') as closed_reason, cause_type,
					coalesce(cause_id::text, '-') as cause_id, recorded_at
				from contract_lifecycle_event where contract_id = ? order by sequence_no""", contractId);
		return rows.stream().map(row -> List.<Object>of(row.get("sequence_no"), row.get("event_type"),
				row.get("closed_reason"), row.get("cause_type"), row.get("cause_id"),
				((java.sql.Timestamp) row.get("recorded_at")).toInstant())).toList();
	}

	private static void migrate(PostgreSQLContainer postgres, String target) {
		var configuration = Flyway.configure()
				.dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
		if (target != null) {
			configuration.target(target);
		}
		configuration.load().migrate();
	}

	private static JdbcTemplate jdbc(PostgreSQLContainer postgres) {
		return new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
				postgres.getPassword()));
	}
}
