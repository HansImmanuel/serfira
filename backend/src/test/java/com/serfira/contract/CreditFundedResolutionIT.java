package com.serfira.contract;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import com.serfira.TestcontainersConfiguration;
import com.serfira.contract.api.CreateAssetRequest;
import com.serfira.contract.api.CreateContractRequest;
import com.serfira.contract.api.CreateCustomerRequest;
import com.serfira.contract.application.ContractCommandService;
import com.serfira.contract.domain.AssetType;
import com.serfira.contract.domain.InterestScheme;
import com.serfira.shared.clock.Clock;
import com.serfira.shared.clock.FixedClock;
import com.serfira.support.FixtureJdbc;
import com.serfira.support.TestJwts;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Receivable resolved by a credit application counts as resolved, per component, for every later reader
 * (task T46, ADR-019 addendum): the waiver pre-check and its V26 backstop, the payment engine's headroom and
 * capacity (ADR-009: an accepted allocation never fails at COMMIT), the write-off split and the settlement
 * quote and execution.
 *
 * <p>Fixture: FLAT 12 months, principal 16,000,000, start 2026-01-15. Credit is booked by paying before
 * anything is due (all EXCESS). On 2026-03-26 periods 1 and 2 are overdue past grace; a 1,000.00 payment
 * bills them and accrues their penalty, paying 1,000.00 of period 1's penalty. The credit applied after it
 * lands on period 1's remaining penalty first (PENALTY → INTEREST → PRINCIPAL). Real commits (MockMvc, no
 * test transaction) so the deferred triggers fire where they do in production.
 */
@Import({TestcontainersConfiguration.class, ContractCreditClockTestConfiguration.class})
@SpringBootTest
@AutoConfigureMockMvc
class CreditFundedResolutionIT {

	private static final UUID SYSTEM_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
	private static final LocalDate START = LocalDate.of(2026, 1, 15);
	private static final LocalDate OVERDUE_DATE = LocalDate.of(2026, 3, 26);
	private static final BigDecimal PAID_BY_PAYMENT = new BigDecimal("1000.00");
	private static final BigDecimal PAID_BY_CREDIT = new BigDecimal("100.00");

	@Autowired
	MockMvc mockMvc;

	@Autowired
	@FixtureJdbc
	JdbcTemplate jdbc;

	@Autowired
	ObjectMapper objectMapper;

	@Autowired
	Clock clock;

	@Autowired
	ContractCommandService contracts;

	private UUID actorId;
	private String adminToken;
	private UUID contractId;

	@BeforeEach
	void seedActor() {
		truncateDomainTables();
		jdbc.update("delete from app_user where id <> ?", SYSTEM_USER_ID);
		actorId = jdbc.queryForObject("""
				insert into app_user (username, password_hash, full_name, role, is_active, created_at, updated_at)
					values (?, 'test-hash', 'Credit Component IT Actor', 'ADMIN_OPERASIONAL', TRUE,
						clock_timestamp(), clock_timestamp())
					returning id""", UUID.class, "credit-component-it-" + UUID.randomUUID());
		adminToken = TestJwts.forRoles(actorId, "ADMIN_OPERASIONAL");
		fixedClock().setDate(START);
		var draft = contracts.create("credit-component-" + UUID.randomUUID(),
				new CreateContractRequest(
						new CreateCustomerRequest("Budi Santoso", "3171012501900001", "08123456789", "Jakarta"),
						new CreateAssetRequest(AssetType.MOTORCYCLE, "Honda", "Beat", null, "B1234XY"),
						new BigDecimal("20000000.00"), new BigDecimal("4000000.00"), 12, InterestScheme.FLAT,
						new BigDecimal("0.0150"), START));
		contracts.activate(draft.id(), null);
		contractId = draft.id();
	}

	@AfterEach
	void leaveCleanSharedDatabase() {
		truncateDomainTables();
	}

	@Test
	void aWaiverCannotWaivePenaltyThatCreditAlreadyPaid() throws Exception {
		BigDecimal gross = creditPaysPartOfPeriodOnePenalty("5000.00", PAID_BY_CREDIT);
		BigDecimal remaining = gross.subtract(PAID_BY_PAYMENT).subtract(PAID_BY_CREDIT);

		MvcResult overWaive = adjust("WAIVE", remaining.add(PAID_BY_CREDIT));
		assertThat(overWaive.getResponse().getStatus()).as(body(overWaive)).isEqualTo(409);
		assertThat(count("penalty_adjustment")).isZero();

		MvcResult exactWaive = adjust("WAIVE", remaining);
		assertThat(exactWaive.getResponse().getStatus()).as(body(exactWaive)).isEqualTo(200);
		assertThat(new BigDecimal(data(exactWaive).get("effective_penalty").asString())).isEqualByComparingTo("0.00");
	}

	@Test
	void theDatabaseRejectsARawAdjustmentBeyondThePenaltyCreditLeft() throws Exception {
		BigDecimal gross = creditPaysPartOfPeriodOnePenalty("5000.00", PAID_BY_CREDIT);
		BigDecimal overByHalfTheCredit = gross.subtract(PAID_BY_PAYMENT).subtract(new BigDecimal("50.00"));

		Throwable thrown = catchThrowable(() -> jdbc.update("""
				insert into penalty_adjustment
					(id, installment_id, adjustment_type, amount, reason, approved_by, created_at, updated_at)
				values (gen_random_uuid(), ?, 'WAIVE', ?, 'raw over-waive', ?, clock_timestamp(), clock_timestamp())
				""", installmentId(1), overByHalfTheCredit, actorId));

		assertThat(sqlStateOf(thrown)).isEqualTo("P0001");
	}

	@Test
	void theDatabaseRejectsARawCreditApplicationBeyondTheRemainingPenalty() throws Exception {
		BigDecimal gross = creditPaysPartOfPeriodOnePenalty("100000.00", PAID_BY_CREDIT);
		BigDecimal overByOneCent = gross.subtract(PAID_BY_PAYMENT).subtract(PAID_BY_CREDIT).add(new BigDecimal("0.01"));
		UUID creditId = jdbc.queryForObject("select id from contract_credit where contract_id = ?", UUID.class,
				contractId);
		// Within the credit's own balance, so only the per-component cap can refuse it.
		assertThat(overByOneCent).isLessThan(new BigDecimal("100000.00").subtract(PAID_BY_CREDIT));

		Throwable thrown = catchThrowable(() -> jdbc.update("""
				insert into contract_credit_application
					(credit_id, installment_id, component, amount, applied_at, created_at, updated_at)
				values (?, ?, 'PENALTY', ?, clock_timestamp(), clock_timestamp(), clock_timestamp())
				""", creditId, installmentId(1), overByOneCent));

		assertThat(sqlStateOf(thrown)).isEqualTo("P0001");
		assertThat(thrown).hasStackTraceContaining("exceed effective penalty");
		assertThat(creditApplied(1, "PENALTY")).isEqualByComparingTo(PAID_BY_CREDIT);
	}

	@Test
	void aPaymentAfterCreditPaidPenaltyAllocatesOnlyTheRemainingPenaltyAndTheNextPaymentCommits() throws Exception {
		BigDecimal gross = creditPaysPartOfPeriodOnePenalty("5000.00", PAID_BY_CREDIT);

		UUID clearing = pay(outstanding(1), "clear-period-1");
		assertThat(allocated(clearing, "PENALTY"))
				.isEqualByComparingTo(gross.subtract(PAID_BY_PAYMENT).subtract(PAID_BY_CREDIT));
		assertThat(installmentStatus(1)).isEqualTo("PAID");

		MvcResult next = payResult(new BigDecimal("1.00"), "one-more-rupiah");
		assertThat(next.getResponse().getStatus()).as(body(next)).isEqualTo(201);
		assertThat(allocatedTo(UUID.fromString(data(next).get("id").asString()), installmentId(1))).isZero();
	}

	@Test
	void aPaymentAfterInterestOnlyCreditLetsTheNextPaymentCommit() throws Exception {
		pay(new BigDecimal("100.00"), "book-credit");
		fixedClock().setDate(START.plusMonths(1).plusDays(1)); // period 1 due, inside the penalty grace
		pay(PAID_BY_PAYMENT, "bill-period-1");
		assertThat(penaltyAmount(1)).isEqualByComparingTo("0.00");
		assertThat(applyCredit(PAID_BY_CREDIT).getResponse().getStatus()).isEqualTo(200);
		assertThat(creditApplied(1, "INTEREST")).isEqualByComparingTo(PAID_BY_CREDIT);

		pay(outstanding(1), "clear-period-1");
		assertThat(installmentStatus(1)).isEqualTo("PAID");

		MvcResult next = payResult(new BigDecimal("1.00"), "one-more-rupiah");
		assertThat(next.getResponse().getStatus()).as(body(next)).isEqualTo(201);
	}

	@Test
	void aWriteOffAfterCreditPaidPenaltyLeavesEveryReceivableAccountAtZero() throws Exception {
		creditPaysPartOfPeriodOnePenalty("5000.00", PAID_BY_CREDIT);

		MvcResult writeOff = mockMvc.perform(post("/api/v1/contracts/" + contractId + "/write-off")
						.header("Authorization", "Bearer " + adminToken)
						.header("Idempotency-Key", "write-off")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"reason\":\"credit component check\",\"version\":"
								+ jdbc.queryForObject("select version from contract where id = ?", Long.class, contractId)
								+ "}"))
				.andReturn();
		assertThat(writeOff.getResponse().getStatus()).as(body(writeOff)).isEqualTo(201);

		assertThat(netReceivable("PIUTANG_DENDA")).isEqualByComparingTo("0.00");
		assertThat(netReceivable("PIUTANG_BUNGA")).isEqualByComparingTo("0.00");
		assertThat(netReceivable("PIUTANG_POKOK")).isEqualByComparingTo("0.00");
	}

	@Test
	void aSettlementNeitherPricesNorChargesPenaltyThatCreditAlreadyPaid() throws Exception {
		creditPaysPartOfPeriodOnePenalty("5000000.00", null);
		assertThat(applyCredit(outstanding(1)).getResponse().getStatus()).isEqualTo(200);
		assertThat(installmentStatus(1)).isEqualTo("PAID");

		MvcResult quote = mockMvc.perform(post("/api/v1/settlements/quote")
						.header("Authorization", "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"contract_id\":\"" + contractId + "\"}"))
				.andReturn();
		assertThat(quote.getResponse().getStatus()).as(body(quote)).isEqualTo(200);
		assertThat(new BigDecimal(data(quote).get("penalty_outstanding").asString()))
				.isEqualByComparingTo(penaltyAmount(2));

		MvcResult settled = mockMvc.perform(post("/api/v1/settlements")
						.header("Authorization", "Bearer " + adminToken)
						.header("Idempotency-Key", "settle")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"quote_id\":\"" + data(quote).get("quote_id").asString() + "\"}"))
				.andReturn();
		assertThat(settled.getResponse().getStatus()).as(body(settled)).isEqualTo(201);
		assertThat(jdbc.queryForObject("""
				select count(*) from settlement_allocation where installment_id = ? and allocation_type = 'PENALTY'
				""", Long.class, installmentId(1))).isZero();
		assertThat(netReceivable("PIUTANG_DENDA")).isEqualByComparingTo("0.00");
	}

	/**
	 * Books {@code creditBooked} of credit before anything is due, moves to the overdue date, pays 1,000.00
	 * (billing periods 1–2, accruing their penalty, paying that much of period 1's penalty) and, when
	 * {@code creditApplied} is given, applies it — onto period 1's remaining penalty. Returns period 1's gross
	 * penalty.
	 */
	private BigDecimal creditPaysPartOfPeriodOnePenalty(String creditBooked, BigDecimal creditApplied)
			throws Exception {
		pay(new BigDecimal(creditBooked), "book-credit");
		fixedClock().setDate(OVERDUE_DATE);
		pay(PAID_BY_PAYMENT, "bill-and-accrue");
		BigDecimal gross = penaltyAmount(1);
		assertThat(gross).isGreaterThan(PAID_BY_PAYMENT.add(new BigDecimal("1000.00")));
		if (creditApplied != null) {
			MvcResult applied = applyCredit(creditApplied);
			assertThat(applied.getResponse().getStatus()).as(body(applied)).isEqualTo(200);
			assertThat(creditApplied(1, "PENALTY")).isEqualByComparingTo(creditApplied);
		}
		return gross;
	}

	private UUID pay(BigDecimal amount, String key) throws Exception {
		MvcResult result = payResult(amount, key);
		assertThat(result.getResponse().getStatus()).as(body(result)).isEqualTo(201);
		return UUID.fromString(data(result).get("id").asString());
	}

	private MvcResult payResult(BigDecimal amount, String key) throws Exception {
		return mockMvc.perform(post("/api/v1/payments")
						.header("Authorization", "Bearer " + adminToken)
						.header("Idempotency-Key", key)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"contract_id\":\"" + contractId + "\",\"amount\":\"" + amount.toPlainString()
								+ "\",\"channel\":\"CASH\"}"))
				.andReturn();
	}

	private MvcResult applyCredit(BigDecimal amount) throws Exception {
		return mockMvc.perform(post("/api/v1/contracts/" + contractId + "/credit/apply")
						.header("Authorization", "Bearer " + adminToken)
						.header("Idempotency-Key", "credit-" + UUID.randomUUID())
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"amount\":\"" + amount.toPlainString() + "\"}"))
				.andReturn();
	}

	private MvcResult adjust(String type, BigDecimal amount) throws Exception {
		Map<String, Object> request = new LinkedHashMap<>();
		request.put("contract_id", contractId.toString());
		request.put("installment_id", installmentId(1).toString());
		request.put("adjustment_type", type);
		request.put("amount", amount);
		request.put("reason", "credit component check");
		return mockMvc.perform(post("/api/v1/penalty-adjustments")
						.header("Authorization", "Bearer " + adminToken)
						.header("Idempotency-Key", UUID.randomUUID().toString())
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(request)))
				.andReturn();
	}

	/** What the borrower still owes on one installment: recognized total net of waivers, less every resolution. */
	private BigDecimal outstanding(int period) {
		return jdbc.queryForObject("""
				select i.principal_amount + i.recognized_interest_amount + i.penalty_amount
					- coalesce((select sum(a.amount) from penalty_adjustment a where a.installment_id = i.id), 0)
					- i.paid_amount - i.settled_amount - i.written_off_amount
				from installment i where i.contract_id = ? and i.period_no = ?
				""", BigDecimal.class, contractId, period);
	}

	private BigDecimal penaltyAmount(int period) {
		return jdbc.queryForObject("select penalty_amount from installment where contract_id = ? and period_no = ?",
				BigDecimal.class, contractId, period);
	}

	private BigDecimal creditApplied(int period, String component) {
		return jdbc.queryForObject("""
				select coalesce(sum(amount), 0) from contract_credit_application
				where installment_id = ? and component = ?
				""", BigDecimal.class, installmentId(period), component);
	}

	private BigDecimal allocated(UUID paymentId, String type) {
		return jdbc.queryForObject("""
				select coalesce(sum(amount), 0) from payment_allocation where payment_id = ? and allocation_type = ?
				""", BigDecimal.class, paymentId, type);
	}

	private BigDecimal allocatedTo(UUID paymentId, UUID installmentId) {
		return jdbc.queryForObject("""
				select coalesce(sum(amount), 0) from payment_allocation where payment_id = ? and installment_id = ?
				""", BigDecimal.class, paymentId, installmentId);
	}

	/** Debit − credit on one receivable account over every journal line of the contract. */
	private BigDecimal netReceivable(String account) {
		return jdbc.queryForObject("""
				select coalesce(sum(debit - credit), 0) from journal_line where contract_id = ? and account_code = ?
				""", BigDecimal.class, contractId, account);
	}

	private UUID installmentId(int period) {
		return jdbc.queryForObject("select id from installment where contract_id = ? and period_no = ?",
				UUID.class, contractId, period);
	}

	private String installmentStatus(int period) {
		return jdbc.queryForObject("select status from installment where contract_id = ? and period_no = ?",
				String.class, contractId, period);
	}

	private long count(String table) {
		return jdbc.queryForObject("select count(*) from " + table, Long.class);
	}

	private JsonNode data(MvcResult result) throws Exception {
		return objectMapper.readTree(result.getResponse().getContentAsString()).get("data");
	}

	private static String body(MvcResult result) throws Exception {
		return result.getResponse().getContentAsString();
	}

	private static String sqlStateOf(Throwable thrown) {
		assertThat(thrown).as("an exception was expected").isNotNull();
		for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
			if (cause instanceof SQLException sqlException) {
				return sqlException.getSQLState();
			}
		}
		throw new AssertionError("no SQLException in the cause chain of " + thrown, thrown);
	}

	private FixedClock fixedClock() {
		return (FixedClock) clock;
	}

	private void truncateDomainTables() {
		jdbc.execute("""
				TRUNCATE TABLE
					document_number_counter, refresh_token, idempotency_keys, payment_void_idempotency, job_run,
					reconciliation_exception, outbox_events,
					settlement_credit_application, settlement_allocation, penalty_adjustment, penalty_accrual,
					contract_credit_application, contract_credit, payment_allocation, payment,
					settlement_quote, settlement, installment, journal_line, journal_entry,
					contract, asset, customer
				CASCADE""");
	}
}
