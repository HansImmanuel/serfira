package com.serfira.penalty;

import com.serfira.TestcontainersConfiguration;
import com.serfira.contract.api.ContractResponse;
import com.serfira.contract.api.CreateAssetRequest;
import com.serfira.contract.api.CreateContractRequest;
import com.serfira.contract.api.CreateCustomerRequest;
import com.serfira.contract.application.ContractCommandService;
import com.serfira.contract.domain.AssetType;
import com.serfira.contract.domain.InterestScheme;
import com.serfira.payment.api.PaymentRequest;
import com.serfira.payment.application.PaymentApplicationService;
import com.serfira.payment.domain.PaymentChannel;
import com.serfira.penalty.application.LockedDailyServicingJob;
import com.serfira.shared.audit.AuditContext;
import com.serfira.shared.clock.Clock;
import com.serfira.shared.clock.FixedClock;
import com.serfira.support.FixtureJdbc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T17 consistency-check behavior (F1 / story L-3, Addendum §7.1/§7.3) against PostgreSQL and Flyway V1–V19.
 * The check runs as the daily job's fourth step; this suite drives it through {@link LockedDailyServicingJob}
 * (the same entry point the other daily-job ITs use) and asserts the {@code consistency-check} {@code job_run}
 * row and the {@code reconciliation_exception} rows it records. The three pure predicates are golden-tested
 * without Spring in {@link ConsistencyCheckEngineTest}.
 */
@Import({TestcontainersConfiguration.class, ConsistencyCheckIT.FixedClockConfig.class})
@SpringBootTest
class ConsistencyCheckIT {

	private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 3, 5);
	private static final String CONSISTENCY = "consistency-check";

	@Autowired
	LockedDailyServicingJob job;

	@Autowired
	ContractCommandService commands;

	@Autowired
	PaymentApplicationService payments;

	@Autowired
	@FixtureJdbc
	JdbcTemplate jdbc;

	@Autowired
	Clock clock;

	@BeforeEach
	void resetState() {
		truncateDomainTables();
		fixedClock().setDate(BUSINESS_DATE);
	}

	@AfterEach
	void leaveSharedDatabaseClean() {
		truncateDomainTables();
	}

	@Test
	void aCleanPortfolioRecordsAConsistencyRunWithNoFailuresAndNoExceptions() {
		UUID contractId = createActiveContract(1, LocalDate.of(2026, 1, 31));
		// A real partial payment through the full path: KAS, allocations and the receivable all move
		// together, so every check (A payment=cash, B allocation=payment, C receivable=ledger) balances.
		payments.create(UUID.randomUUID().toString(),
				new PaymentRequest(contractId, new BigDecimal("500000.00"), PaymentChannel.CASH));

		job.run(BUSINESS_DATE);

		assertConsistencyRun(1, 0, "COMPLETED");
		assertThat(reconciliationExceptionCount()).isZero();
	}

	@Test
	void aContractWithNoActivityStillReconcilesCleanly() {
		createActiveContract(2, LocalDate.of(2026, 3, 1));

		job.run(BUSINESS_DATE);

		assertConsistencyRun(1, 0, "COMPLETED");
		assertThat(reconciliationExceptionCount()).isZero();
	}

	@Test
	void aPaymentWithoutItsCashJournalIsFlaggedByCheckAWithoutMutation() {
		UUID contractId = createActiveContract(3, LocalDate.of(2026, 1, 31));
		// Corrupted fixture: a POSTED payment recorded WITHOUT its KAS cash journal. The real write path
		// posts the KAS journal and the allocations atomically; here the allocations are present (so the
		// payment is committable and check B balances) but the KAS cash entry is missing, so only check A
		// drifts (payment 750,000 vs KAS 0).
		insertPaymentMissingCashJournal(contractId, new BigDecimal("750000.00"));

		job.run(BUSINESS_DATE);

		// The contract is still checked (processed) but failed a reconciliation, so the row is FAILED.
		assertConsistencyRun(1, 1, "FAILED");
		assertThat(reconciliationExceptionCount()).isEqualTo(1L);
		assertException(contractId, "PAYMENT_CASH", "750000.00", "0.00", "750000.00");
		// "Report, do not fix": the stray payment and its allocation are untouched, no KAS journal created.
		assertThat(postedPaymentCount(contractId)).isEqualTo(1L);
		assertThat(allocationCount(contractId)).isEqualTo(1L);
		assertThat(paymentJournalCount(contractId)).isZero();
	}

	@Test
	void anUnderAllocatedPaymentIsFlaggedByCheckBWithoutMutation() {
		UUID contractId = createActiveContract(9, LocalDate.of(2026, 1, 31));
		// Corrupted fixture: a POSTED payment of 750,000 with its full KAS cash journal but only 500,000 of
		// allocations, so only check B drifts. The application can never write this: the database rejects at
		// COMMIT any payment whose allocations do not sum to its amount. Drift of this shape can only enter
		// from outside those guards (a restore or bulk load that skips triggers, a trigger dropped by hand),
		// which is the case check B exists for. The fixture reproduces that bypass the same way: one
		// transaction with session_replication_role = replica, which skips every trigger, the deferred
		// allocation backstops included.
		insertUnderAllocatedPaymentBypassingTriggers(contractId, new BigDecimal("750000.00"),
				new BigDecimal("500000.00"));

		job.run(BUSINESS_DATE);

		assertConsistencyRun(1, 1, "FAILED");
		assertThat(reconciliationExceptionCount()).isEqualTo(1L);
		// expected = the POSTED payment total, actual = its allocation total, diff = expected - actual.
		assertException(contractId, "ALLOCATION_PAYMENT", "750000.00", "500000.00", "250000.00");
		// "Report, do not fix": the payment, its one allocation and its cash journal are untouched.
		assertThat(postedPaymentCount(contractId)).isEqualTo(1L);
		assertThat(allocationCount(contractId)).isEqualTo(1L);
		assertThat(paymentJournalCount(contractId)).isEqualTo(1L);
	}

	@Test
	void theDatabaseRejectsAnUnderAllocatedPaymentWhenTriggersAreActive() {
		UUID contractId = createActiveContract(10, LocalDate.of(2026, 1, 31));

		// The same fixture without the bypass must fail at COMMIT. This keeps the check-B test honest: if the
		// backstop is ever dropped, this test fails and the bypass above is no longer the only way in.
		assertThatThrownBy(() -> jdbc.update(UNDER_ALLOCATED_PAYMENT_SQL,
				underAllocatedPaymentArgs(contractId, new BigDecimal("750000.00"), new BigDecimal("500000.00"))))
				.isInstanceOf(DataAccessException.class)
				.hasMessageContaining("does not match payment amount");
		assertThat(postedPaymentCount(contractId)).isZero();
	}

	@Test
	void aStrayReceivableLedgerEntryIsFlaggedByCheckCWithASignedDiff() {
		UUID contractId = createActiveContract(4, LocalDate.of(2026, 1, 31));
		// Corrupted fixture: a balanced but spurious extra PIUTANG_POKOK entry raises the ledger receivable
		// above what the installment schedule says is owed — check C drift. It is balanced (Dr PIUTANG_POKOK
		// / Cr PENDAPATAN_BUNGA), so it passes the V3/V12 balance triggers; it is "drift" only relative to
		// the installments, which is exactly what check C exists to catch.
		insertStrayReceivableEntry(contractId, new BigDecimal("250000.00"));

		job.run(BUSINESS_DATE);

		assertConsistencyRun(1, 1, "FAILED");
		assertThat(reconciliationExceptionCount()).isEqualTo(1L);
		// expected (schedule residual) is 250,000 LESS than the inflated ledger balance, so diff is negative.
		BigDecimal scheduleResidual = receivableResidualFromSchedule(contractId);
		BigDecimal ledgerReceivable = scheduleResidual.add(new BigDecimal("250000.00"));
		assertException(contractId, "RECEIVABLE_INSTALLMENT",
				scheduleResidual.toPlainString(), ledgerReceivable.toPlainString(), "-250000.00");
	}

	@Test
	void driftOnOneContractDoesNotStopOrFlagACleanContract() {
		UUID clean = createActiveContract(5, LocalDate.of(2026, 3, 1));
		UUID drifted = createActiveContract(6, LocalDate.of(2026, 1, 31));
		// A-only drift (missing KAS journal). This test proves per-contract isolation: one drifted contract
		// must not stop or flag a clean one.
		insertPaymentMissingCashJournal(drifted, new BigDecimal("100000.00"));

		job.run(BUSINESS_DATE);

		// Two contracts checked; one drifted. One job_run row, processed=2, failed=1 → FAILED (A-9).
		assertConsistencyRun(2, 1, "FAILED");
		assertThat(reconciliationExceptionCountFor(clean)).isZero();
		assertThat(reconciliationExceptionCountFor(drifted)).isEqualTo(1L);
	}

	@Test
	void rerunningTheSameDateDoesNotDuplicateAnOpenException() {
		UUID contractId = createActiveContract(8, LocalDate.of(2026, 1, 31));
		// A-only drift (missing KAS journal). The first run records exactly one OPEN row (check A).
		insertPaymentMissingCashJournal(contractId, new BigDecimal("750000.00"));

		job.run(BUSINESS_DATE);
		assertThat(reconciliationExceptionCount()).isEqualTo(1L);

		// A same-date re-run of a still-drifting contract (a supported workflow) must not add a second OPEN
		// row for the same (contract, date, check): recording is idempotent per that key (PR #12 review).
		job.run(BUSINESS_DATE);

		assertThat(reconciliationExceptionCount()).isEqualTo(1L);
		assertException(contractId, "PAYMENT_CASH", "750000.00", "0.00", "750000.00");
	}

	@Test
	void everyConsistencyRowIsWrittenAsSystem() {
		createActiveContract(7, LocalDate.of(2026, 1, 31));

		job.run(BUSINESS_DATE);

		assertThat(jdbc.queryForObject(
				"select count(*) from job_run where job_name = ? and created_by is distinct from ?",
				Long.class, CONSISTENCY, AuditContext.SYSTEM_USER_ID)).isZero();
	}

	private UUID createActiveContract(int sequence, LocalDate plannedStartDate) {
		ContractResponse draft = commands.create("consistency-" + sequence + "-" + UUID.randomUUID(),
				new CreateContractRequest(
						new CreateCustomerRequest("Consistency Customer " + sequence,
								String.format("31710125039%05d", sequence),
								String.format("08125000%04d", sequence), "Jakarta"),
						new CreateAssetRequest(AssetType.MOTORCYCLE, "Honda", "Beat", null,
								String.format("B%04dCON", sequence)),
						new BigDecimal("20000000.00"), new BigDecimal("4000000.00"), 12,
						InterestScheme.FLAT, new BigDecimal("0.0150"), plannedStartDate));
		commands.activate(draft.id(), null);
		return draft.id();
	}

	/**
	 * Inserts a POSTED payment WITHOUT its KAS cash journal, so only consistency check A
	 * ({@code payment vs KAS}) drifts. The payment carries a single EXCESS allocation summing to its amount
	 * so V12's {@code assert_payment_has_allocations()} deferred backstop is satisfied (a zero-allocation
	 * payment is uncommittable); EXCESS carries no installment and no component cap. The payment and its
	 * allocation are inserted in ONE data-modifying CTE because the backstop fires at COMMIT and
	 * JdbcTemplate auto-commits each statement.
	 */
	private void insertPaymentMissingCashJournal(UUID contractId, BigDecimal amount) {
		jdbc.update("""
				with p as (
					insert into payment (id, payment_no, contract_id, amount, channel, paid_at, status,
						idempotency_key, version, created_at, created_by, updated_at, updated_by)
					values (gen_random_uuid(), ?, ?, ?, 'CASH', clock_timestamp(), 'POSTED', ?, 0,
						clock_timestamp(), ?, clock_timestamp(), ?)
					returning id
				)
				insert into payment_allocation (id, payment_id, installment_id, allocation_type, amount,
					created_at, created_by, updated_at, updated_by)
				select gen_random_uuid(), p.id, null, 'EXCESS', ?, clock_timestamp(), ?, clock_timestamp(), ?
				from p
				""", "PAY-TEST-" + UUID.randomUUID().toString().substring(0, 8), contractId, amount,
				"stray-" + UUID.randomUUID(), AuditContext.SYSTEM_USER_ID, AuditContext.SYSTEM_USER_ID,
				amount, AuditContext.SYSTEM_USER_ID, AuditContext.SYSTEM_USER_ID);
	}

	/**
	 * A POSTED payment with its balanced KAS cash journal (Dr KAS / Cr TITIPAN_NASABAH, the posting of an
	 * all-EXCESS payment) and one EXCESS allocation of {@code allocated}. With {@code allocated} below
	 * {@code amount} only check B drifts: A sees the full cash, and C is untouched because no PIUTANG_*
	 * account moves. Everything is one data-modifying CTE, so the statement is its own transaction.
	 */
	private static final String UNDER_ALLOCATED_PAYMENT_SQL = """
			with p as (
				insert into payment (id, payment_no, contract_id, amount, channel, paid_at, status,
					idempotency_key, version, created_at, created_by, updated_at, updated_by)
				values (gen_random_uuid(), ?, ?, ?, 'CASH', clock_timestamp(), 'POSTED', ?, 0,
					clock_timestamp(), ?, clock_timestamp(), ?)
				returning id, contract_id, amount
			), a as (
				insert into payment_allocation (id, payment_id, installment_id, allocation_type, amount,
					created_at, created_by, updated_at, updated_by)
				select gen_random_uuid(), p.id, null, 'EXCESS', ?, clock_timestamp(), ?, clock_timestamp(), ?
				from p
				returning payment_id
			), e as (
				insert into journal_entry (id, entry_date, ref_type, ref_id, description, posted_at,
					created_at, created_by, updated_at, updated_by)
				select gen_random_uuid(), clock_timestamp(), 'PAYMENT', p.id, 'under-allocated test payment',
					clock_timestamp(), clock_timestamp(), ?, clock_timestamp(), ?
				from p
				returning id
			), cash as (
				insert into journal_line (id, journal_entry_id, entry_date, account_code, debit, credit,
					contract_id, created_at, created_by, updated_at, updated_by)
				select gen_random_uuid(), e.id, clock_timestamp(), 'KAS', p.amount, 0, p.contract_id,
					clock_timestamp(), ?, clock_timestamp(), ? from e, p
				returning journal_entry_id
			)
			insert into journal_line (id, journal_entry_id, entry_date, account_code, debit, credit,
				contract_id, created_at, created_by, updated_at, updated_by)
			select gen_random_uuid(), e.id, clock_timestamp(), 'TITIPAN_NASABAH', 0, p.amount, p.contract_id,
				clock_timestamp(), ?, clock_timestamp(), ? from e, p
			""";

	private static Object[] underAllocatedPaymentArgs(UUID contractId, BigDecimal amount, BigDecimal allocated) {
		UUID system = AuditContext.SYSTEM_USER_ID;
		return new Object[] {
				"PAY-TEST-" + UUID.randomUUID().toString().substring(0, 8), contractId, amount,
				"under-allocated-" + UUID.randomUUID(), system, system,
				allocated, system, system,
				system, system,
				system, system,
				system, system };
	}

	/**
	 * Inserts the under-allocated payment with every trigger skipped, on one connection, in one transaction.
	 * {@code set local session_replication_role = replica} needs a superuser (the Testcontainers role is one;
	 * the application role is not) and ends with the transaction, so the bypass cannot leak to another
	 * statement or test.
	 */
	private void insertUnderAllocatedPaymentBypassingTriggers(UUID contractId, BigDecimal amount,
			BigDecimal allocated) {
		Object[] args = underAllocatedPaymentArgs(contractId, amount, allocated);
		jdbc.execute((Connection connection) -> {
			boolean previousAutoCommit = connection.getAutoCommit();
			connection.setAutoCommit(false);
			try (Statement role = connection.createStatement();
					PreparedStatement insert = connection.prepareStatement(UNDER_ALLOCATED_PAYMENT_SQL)) {
				role.execute("set local session_replication_role = replica");
				for (int i = 0; i < args.length; i++) {
					insert.setObject(i + 1, args[i]);
				}
				insert.executeUpdate();
				connection.commit();
			}
			catch (RuntimeException | SQLException ex) {
				connection.rollback();
				throw ex;
			}
			finally {
				connection.setAutoCommit(previousAutoCommit);
			}
			return null;
		});
	}

	private void insertStrayReceivableEntry(UUID contractId, BigDecimal amount) {
		// The entry and its two balanced lines must be inserted in ONE statement (a data-modifying CTE):
		// the V12 parent-side deferred backstop assert_journal_entry_has_balanced_lines() fires at COMMIT,
		// and JdbcTemplate auto-commits each statement, so inserting the entry on its own would trip the
		// "≥ 2 balanced lines" check before the lines exist. The resulting entry is balanced
		// (Dr PIUTANG_POKOK / Cr PENDAPATAN_BUNGA) and so passes V3/V12 balance; it is "drift" only relative
		// to the installment schedule, which is exactly what consistency check C targets.
		UUID entryId = UUID.randomUUID();
		jdbc.update("""
				with e as (
					insert into journal_entry (id, entry_date, ref_type, ref_id, description, posted_at,
						created_at, created_by, updated_at, updated_by)
					values (?, clock_timestamp(), 'BILLING', gen_random_uuid(), 'stray test entry', clock_timestamp(),
						clock_timestamp(), ?, clock_timestamp(), ?)
					returning id
				), l1 as (
					insert into journal_line (id, journal_entry_id, entry_date, account_code, debit, credit,
						contract_id, created_at, created_by, updated_at, updated_by)
					select gen_random_uuid(), e.id, clock_timestamp(), 'PIUTANG_POKOK', ?, 0, ?,
						clock_timestamp(), ?, clock_timestamp(), ? from e
					returning journal_entry_id
				)
				insert into journal_line (id, journal_entry_id, entry_date, account_code, debit, credit,
					contract_id, created_at, created_by, updated_at, updated_by)
				select gen_random_uuid(), e.id, clock_timestamp(), 'PENDAPATAN_BUNGA', 0, ?, ?,
					clock_timestamp(), ?, clock_timestamp(), ? from e
				""", entryId, AuditContext.SYSTEM_USER_ID, AuditContext.SYSTEM_USER_ID,
				amount, contractId, AuditContext.SYSTEM_USER_ID, AuditContext.SYSTEM_USER_ID,
				amount, contractId, AuditContext.SYSTEM_USER_ID, AuditContext.SYSTEM_USER_ID);
	}

	private BigDecimal receivableResidualFromSchedule(UUID contractId) {
		return jdbc.queryForObject("""
				select coalesce(sum(
					principal_amount + recognized_interest_amount + penalty_amount
					- paid_amount - settled_amount - written_off_amount), 0)
				from installment where contract_id = ?
				""", BigDecimal.class, contractId);
	}

	private void assertConsistencyRun(int processed, int failed, String status) {
		assertThat(jdbc.queryForObject("""
				select count(*) from job_run
				where business_date = ? and job_name = ? and records_processed = ? and records_failed = ?
					and status = ? and finished_at is not null
				""", Long.class, BUSINESS_DATE, CONSISTENCY, processed, failed, status)).isEqualTo(1L);
	}

	private void assertException(UUID contractId, String checkType, String expected, String actual, String diff) {
		assertThat(jdbc.queryForObject("""
				select count(*) from reconciliation_exception
				where contract_id = ? and check_type = ? and check_date = ? and status = 'OPEN'
					and expected_amount = ? and actual_amount = ? and diff_amount = ?
				""", Long.class, contractId, checkType, BUSINESS_DATE,
				new BigDecimal(expected), new BigDecimal(actual), new BigDecimal(diff))).isEqualTo(1L);
	}

	private long reconciliationExceptionCount() {
		return jdbc.queryForObject("select count(*) from reconciliation_exception", Long.class);
	}

	private long reconciliationExceptionCountFor(UUID contractId) {
		return jdbc.queryForObject("select count(*) from reconciliation_exception where contract_id = ?",
				Long.class, contractId);
	}

	private long postedPaymentCount(UUID contractId) {
		return jdbc.queryForObject("select count(*) from payment where contract_id = ? and status = 'POSTED'",
				Long.class, contractId);
	}

	private long allocationCount(UUID contractId) {
		return jdbc.queryForObject("""
				select count(*) from payment_allocation pa
				join payment p on p.id = pa.payment_id
				where p.contract_id = ?
				""", Long.class, contractId);
	}

	private long paymentJournalCount(UUID contractId) {
		return jdbc.queryForObject("""
				select count(distinct je.id)
				from journal_entry je
				join journal_line jl on jl.journal_entry_id = je.id
				where jl.contract_id = ? and je.ref_type = 'PAYMENT'
				""", Long.class, contractId);
	}

	private FixedClock fixedClock() {
		return (FixedClock) clock;
	}

	private void truncateDomainTables() {
		jdbc.execute("""
				TRUNCATE TABLE
					document_number_counter, refresh_token, idempotency_keys, job_run,
					reconciliation_exception, outbox_events,
					settlement_credit_application, settlement_allocation, penalty_adjustment, penalty_accrual,
					contract_credit_application, contract_credit, payment_allocation, payment,
					settlement_quote, settlement, installment, journal_line, journal_entry,
					contract, asset, customer
				CASCADE""");
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class FixedClockConfig {
		@Bean
		@Primary
		Clock fixedClock() {
			return new FixedClock(BUSINESS_DATE);
		}
	}
}
