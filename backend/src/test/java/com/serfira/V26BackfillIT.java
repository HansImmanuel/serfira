package com.serfira;

import java.math.BigDecimal;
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
 * V26 (task T46) backfills the component of every existing credit application by replaying the
 * PENALTY → INTEREST → PRINCIPAL waterfall against what POSTED payments left of each component, splitting a
 * row that spans components, and aborts when the result disagrees with the CREDIT_APPLICATION journal.
 *
 * <p>Fixture (raw SQL at schema V25, one transaction so the deferred triggers see a coherent state): one
 * installment with 500.00 of penalty and 11,250.00 of recognized interest; a 1,200.00 payment pays 200.00
 * of that penalty and leaves 1,000.00 of EXCESS, booked as credit; 800.00 of that credit was applied in one
 * row, which the journal records as 300.00 of penalty and 500.00 of interest.
 */
@Testcontainers
class V26BackfillIT {

	private static final DockerImageName POSTGRES = DockerImageName.parse("postgres:16");

	@Test
	void aRowSpanningPenaltyAndInterestIsSplitPerComponentWithItsTotalConserved() {
		try (PostgreSQLContainer postgres = new PostgreSQLContainer(POSTGRES)) {
			postgres.start();
			migrate(postgres, "25");
			JdbcTemplate jdbc = jdbc(postgres);
			Seed seed = seedCreditApplication(jdbc, "PIUTANG_DENDA", "PIUTANG_BUNGA");

			migrate(postgres, null);

			List<Map<String, Object>> rows = jdbc.queryForList("""
					select component, amount, credit_id, installment_id, applied_at from contract_credit_application
					order by component""");
			assertThat(rows).extracting(row -> row.get("component"), row -> (BigDecimal) row.get("amount"))
					.containsExactly(org.assertj.core.groups.Tuple.tuple("INTEREST", new BigDecimal("500.00")),
							org.assertj.core.groups.Tuple.tuple("PENALTY", new BigDecimal("300.00")));
			assertThat(rows).allSatisfy(row -> {
				assertThat(row.get("credit_id")).isEqualTo(seed.creditId());
				assertThat(row.get("installment_id")).isEqualTo(seed.installmentId());
			});
			assertThat(rows.stream().map(row -> row.get("applied_at")).distinct()).hasSize(1);
			assertThat(jdbc.queryForObject("""
					select is_nullable from information_schema.columns
					where table_name = 'contract_credit_application' and column_name = 'component'
					""", String.class)).isEqualTo("NO");
		}
	}

	@Test
	void aBackfillThatDisagreesWithTheJournalAbortsTheMigration() {
		try (PostgreSQLContainer postgres = new PostgreSQLContainer(POSTGRES)) {
			postgres.start();
			migrate(postgres, "25");
			JdbcTemplate jdbc = jdbc(postgres);
			// The journal says the whole application went to principal; the replay says penalty and interest.
			seedCreditApplication(jdbc, "PIUTANG_POKOK", "PIUTANG_POKOK");

			Throwable thrown = catchThrowable(() -> migrate(postgres, null));

			assertThat(thrown).hasStackTraceContaining("do not match the CREDIT_APPLICATION journal");
			assertThat(jdbc.queryForObject("""
					select count(*) from information_schema.columns
					where table_name = 'contract_credit_application' and column_name = 'component'
					""", Long.class)).isZero();
		}
	}

	private record Seed(UUID creditId, UUID installmentId) {
	}

	/**
	 * Seeds the fixture; the CREDIT_APPLICATION journal credits {@code penaltyAccount} with 300.00 and
	 * {@code interestAccount} with 500.00.
	 */
	private static Seed seedCreditApplication(JdbcTemplate jdbc, String penaltyAccount, String interestAccount) {
		TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
		return tx.execute(status -> {
			UUID customerId = jdbc.queryForObject("""
					insert into customer (full_name, nik, nik_hash, phone, phone_lookup, created_at, updated_at)
						values ('V26 Customer', 'v26-nik-cipher', repeat('a', 64), 'v26-phone-cipher', repeat('b', 64),
							clock_timestamp(), clock_timestamp())
						returning id""", UUID.class);
			UUID assetId = jdbc.queryForObject("""
					insert into asset (asset_type, brand, model, created_at, updated_at)
						values ('MOTORCYCLE', 'Honda', 'Beat', clock_timestamp(), clock_timestamp())
						returning id""", UUID.class);
			UUID contractId = jdbc.queryForObject("""
					insert into contract (contract_no, customer_id, asset_id, asset_price, principal, down_payment,
						tenor_months, interest_scheme, interest_rate, grace_period_days, penalty_rate_daily,
						created_at, updated_at)
						values ('MF-V26-0001', ?, ?, 1000000.00, 900000.00, 100000.00, 12, 'FLAT', 0.0150, 3, 0.0010,
							clock_timestamp(), clock_timestamp())
						returning id""", UUID.class, customerId, assetId);
			UUID installmentId = jdbc.queryForObject("""
					insert into installment (contract_id, period_no, due_date, principal_amount, interest_amount,
						recognized_interest_amount, penalty_amount, created_at, updated_at)
						values (?, 1, date '2026-02-28', 75000.00, 11250.00, 11250.00, 500.00,
							clock_timestamp(), clock_timestamp())
						returning id""", UUID.class, contractId);
			UUID paymentId = jdbc.queryForObject("""
					insert into payment (payment_no, contract_id, amount, channel, paid_at, idempotency_key,
						created_at, updated_at)
						values ('PAY-V26-0001', ?, 1200.00, 'CASH', clock_timestamp(), 'v26-key',
							clock_timestamp(), clock_timestamp())
						returning id""", UUID.class, contractId);
			jdbc.update("""
					insert into payment_allocation (payment_id, installment_id, allocation_type, amount, created_at, updated_at)
						values (?, ?, 'PENALTY', 200.00, clock_timestamp(), clock_timestamp())""", paymentId, installmentId);
			UUID excessId = jdbc.queryForObject("""
					insert into payment_allocation (payment_id, installment_id, allocation_type, amount, created_at, updated_at)
						values (?, null, 'EXCESS', 1000.00, clock_timestamp(), clock_timestamp())
						returning id""", UUID.class, paymentId);
			UUID creditId = jdbc.queryForObject("""
					insert into contract_credit (contract_id, source_payment_allocation_id, amount, status,
						created_at, updated_at)
						values (?, ?, 1000.00, 'AVAILABLE', clock_timestamp(), clock_timestamp())
						returning id""", UUID.class, contractId, excessId);
			UUID applicationId = jdbc.queryForObject("""
					insert into contract_credit_application (credit_id, installment_id, amount, applied_at,
						created_at, updated_at)
						values (?, ?, 800.00, timestamptz '2026-03-01 10:00:00+07', clock_timestamp(), clock_timestamp())
						returning id""", UUID.class, creditId, installmentId);
			UUID entryId = jdbc.queryForObject("""
					insert into journal_entry (entry_date, ref_type, ref_id, posted_at, created_at)
						values (timestamptz '2026-03-01 10:00:00+07', 'CREDIT_APPLICATION', ?, clock_timestamp(),
							clock_timestamp())
						returning id""", UUID.class, applicationId);
			journalLine(jdbc, entryId, contractId, "TITIPAN_NASABAH", "800.00", "0");
			journalLine(jdbc, entryId, contractId, penaltyAccount, "0", "300.00");
			journalLine(jdbc, entryId, contractId, interestAccount, "0", "500.00");
			return new Seed(creditId, installmentId);
		});
	}

	private static void journalLine(JdbcTemplate jdbc, UUID entryId, UUID contractId, String account, String debit,
			String credit) {
		jdbc.update("""
				insert into journal_line (journal_entry_id, entry_date, account_code, debit, credit, contract_id, created_at)
					values (?, timestamptz '2026-03-01 10:00:00+07', ?, ?, ?, ?, clock_timestamp())""",
				entryId, account, new BigDecimal(debit), new BigDecimal(credit), contractId);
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
