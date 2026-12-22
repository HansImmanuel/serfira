package com.serfira.reporting;

import com.serfira.TestcontainersConfiguration;
import com.serfira.contract.application.AgingReportSourcePort;
import com.serfira.contract.application.CollectionCohortSourcePort;
import com.serfira.payment.PaymentClockTestConfiguration;
import com.serfira.payment.application.CollectedAllocationPort;
import com.serfira.penalty.application.LockedDailyServicingJob;
import com.serfira.reporting.api.AgingReportResponse;
import com.serfira.reporting.api.ContractAgingRow;
import com.serfira.reporting.application.AgingReportService;
import com.serfira.reporting.application.OutstandingMetrics;
import com.serfira.reporting.application.OutstandingReportService;
import com.serfira.reporting.application.ReportCutoff;
import com.serfira.settlement.application.SettlementCashPort;
import com.serfira.shared.clock.Clock;
import com.serfira.shared.clock.FixedClock;
import com.serfira.shared.security.AppRole;
import com.serfira.support.FixtureJdbc;
import com.serfira.support.TestJwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * A report for a past business date never changes, whatever is recorded afterwards. The day's own report is
 * captured on that day through the entry point the HTTP endpoint uses; after each later event the same day is
 * computed again from the history and must be identical in every figure and row.
 *
 * <p>Money moves through the real API with the clock walked from day to day. The clock configuration is the
 * payment suites' one, so this class shares their application context; each test sets its own date.
 */
@Import({TestcontainersConfiguration.class, PaymentClockTestConfiguration.class})
@SpringBootTest
@AutoConfigureMockMvc
class HistoricalReportStabilityIT {

	private static final UUID SYSTEM_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
	private static final LocalDate START = LocalDate.of(2026, 1, 31);
	private static final LocalDate FIRST_DUE = LocalDate.of(2026, 2, 28);
	private static final LocalDate SECOND_DUE = LocalDate.of(2026, 3, 31);
	private static final String PERIOD_TOTAL = "1573333.33";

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
	LockedDailyServicingJob job;

	@Autowired
	OutstandingReportService outstandingReports;

	@Autowired
	AgingReportService agingReports;

	@Autowired
	AgingReportSourcePort owedInstallments;

	@Autowired
	CollectionCohortSourcePort cohort;

	@Autowired
	CollectedAllocationPort collected;

	@Autowired
	SettlementCashPort settlementCash;

	@Autowired
	PlatformTransactionManager transactionManager;

	private final Map<LocalDate, Captured> capturedByDay = new LinkedHashMap<>();
	private String token;
	private int fixtureNo;

	@BeforeEach
	void resetAndSeedActor() {
		truncateDomainTables();
		jdbc.update("delete from app_user where id <> ?", SYSTEM_USER_ID);
		UUID actorId = jdbc.queryForObject("""
				insert into app_user (username, password_hash, full_name, role, is_active, created_at, updated_at)
					values (?, 'test-hash', 'Stability IT Actor', 'ADMIN_OPERASIONAL', TRUE,
						clock_timestamp(), clock_timestamp())
					returning id""", UUID.class, "stability-it-actor-" + UUID.randomUUID());
		token = TestJwts.forRoles(actorId, AppRole.ADMIN_OPERASIONAL.name());
		on(START);
	}

	@AfterEach
	void leaveCleanSharedDatabase() {
		truncateDomainTables();
		jdbc.update("delete from app_user where id <> ?", SYSTEM_USER_ID);
	}

	@Test
	void laterEventsNeverChangeThePastDaysReports() throws Exception {
		UUID voided = activateContract();
		UUID late = activateContract();
		UUID settled = activateContract();
		UUID writtenOff = activateContract();
		capture(START);

		// 28 Feb: period 1 falls due and is billed. Two contracts pay it, one of them too much.
		on(FIRST_DUE);
		job.run(FIRST_DUE);
		UUID payment = paymentId(pay(voided, "voided-p1", PERIOD_TOTAL));
		pay(settled, "settled-p1", "3573333.33");
		capture(FIRST_DUE);

		// 10 March: the two unpaid contracts are late and accrue penalty.
		LocalDate accrual = LocalDate.of(2026, 3, 10);
		on(accrual);
		job.run(accrual);
		assertThat(installmentAmount(late, 1, "penalty_amount")).isPositive();
		capture(accrual);

		// 12 March: February's payment is voided. February and 10 March keep counting it.
		LocalDate voidDay = LocalDate.of(2026, 3, 12);
		on(voidDay);
		voidPayment(payment);
		capture(voidDay);

		// 14 March: a partial payment, then part of the remaining penalty is reduced.
		LocalDate adjusted = LocalDate.of(2026, 3, 14);
		on(adjusted);
		pay(late, "late-partial", "10000.00");
		reducePenalty(late, installmentId(late, 1), new BigDecimal("1000.00"));
		capture(adjusted);

		// 16 March: a contract is activated with a start date of 31 January. It exists from 16 March on, and the
		// earlier days, although after its start date, never show it.
		LocalDate backdatedDay = LocalDate.of(2026, 3, 16);
		on(backdatedDay);
		UUID backdated = activateContract();
		capture(backdatedDay);

		// 31 March: period 2 is billed and customer credit resolves it on one contract.
		on(SECOND_DUE);
		job.run(SECOND_DUE);
		applyCredit(settled);
		capture(SECOND_DUE);

		// 5 April: that contract settles early.
		LocalDate settleDay = LocalDate.of(2026, 4, 5);
		on(settleDay);
		settle(settled);
		capture(settleDay);

		// 20 April: another contract is written off.
		LocalDate writeOffDay = LocalDate.of(2026, 4, 20);
		on(writeOffDay);
		job.run(writeOffDay);
		writeOff(writtenOff);
		capture(writeOffDay);

		// The days really differ, and the two contracts closed since are still rows of the days they were active.
		assertThat(capturedByDay.values()).extracting(day -> day.metrics().totalOutstanding()).doesNotHaveDuplicates();
		assertThat(contractRows(SECOND_DUE)).contains(settled, writtenOff, backdated);
		assertThat(contractRows(adjusted)).doesNotContain(backdated);
		assertThat(contractRows(writeOffDay)).containsExactlyInAnyOrder(voided, late, backdated);
		assertThat(capturedByDay.get(FIRST_DUE).metrics().collected()).isEqualByComparingTo("3146666.66");
		assertThat(capturedByDay.get(voidDay).metrics().accountsReceivable())
				.isGreaterThan(capturedByDay.get(accrual).metrics().accountsReceivable());
	}

	@Test
	void anEventOnTheDayCountsUntilMidnightAndOneAtMidnightBelongsToTheNextDay() throws Exception {
		UUID contract = activateContract();
		fixedClock().set(FIRST_DUE.atTime(LocalTime.of(23, 59, 59)).atZone(clock.zone()).toOffsetDateTime());
		pay(contract, "last-second", "1000.00");
		on(FIRST_DUE.plusDays(1));
		pay(contract, "midnight", "500.00");

		assertThat(at(FIRST_DUE).collected()).isEqualByComparingTo("1000.00");
		// The February cohort seen one day later: read the same installments, now with both payments.
		BigDecimal dayBefore = at(FIRST_DUE).totalOutstanding();
		assertThat(at(FIRST_DUE.plusDays(1)).totalOutstanding()).isEqualByComparingTo(dayBefore.subtract(
				new BigDecimal("500.00")));
	}

	@Test
	void everySourceOfOneReportReadsTheSameDatabaseSnapshot() throws Exception {
		UUID contract = activateContract();
		on(FIRST_DUE);
		job.run(FIRST_DUE);
		// A payment commits after the report has read its cohort and before it reads what was collected.
		OutstandingReportService interrupted = transactional(new OutstandingReportService(owedInstallments,
				(from, to, before) -> {
					var installments = cohort.findCohort(from, to, before);
					inAnotherThread(() -> pay(contract, "concurrent", PERIOD_TOTAL));
					return installments;
				}, collected, settlementCash, clock));

		OutstandingMetrics report = interrupted.outstanding(null);

		assertThat(installmentAmount(contract, 1, "paid_amount")).isEqualByComparingTo(PERIOD_TOTAL);
		assertThat(report.collected()).isEqualByComparingTo("0.00");
		assertThat(report.accountsReceivable()).isEqualByComparingTo(PERIOD_TOTAL);
		// The next report starts after the commit and counts it on both sides.
		OutstandingMetrics next = outstandingReports.outstanding(null);
		assertThat(next.collected()).isEqualByComparingTo(PERIOD_TOTAL);
		assertThat(next.accountsReceivable()).isEqualByComparingTo("0.00");
	}

	// -------------------------------------------------------------------------------------------------------
	// Capture and compare
	// -------------------------------------------------------------------------------------------------------

	private record Captured(OutstandingMetrics metrics, AgingReportResponse aging) {
	}

	/** Captures the day's own reports, then recomputes every captured day and compares it. */
	private void capture(LocalDate day) {
		assertThat(clock.today()).isEqualTo(day);
		capturedByDay.put(day, new Captured(outstandingReports.outstanding(null),
				agingReports.aging(null, 0, 100)));
		capturedByDay.forEach((past, expected) -> {
			ReportCutoff cutoff = ReportCutoff.endOf(past, clock.zone());
			assertThat(outstandingReports.outstandingAsAt(cutoff))
					.as("outstanding report of %s, computed on %s", past, day).isEqualTo(expected.metrics());
			assertThat(agingReports.agingAsAt(cutoff, 0, 100))
					.as("aging report of %s, computed on %s", past, day).isEqualTo(expected.aging());
		});
	}

	private List<UUID> contractRows(LocalDate day) {
		return capturedByDay.get(day).aging().contracts().content().stream().map(ContractAgingRow::contractId).toList();
	}

	private OutstandingMetrics at(LocalDate day) {
		return outstandingReports.outstandingAsAt(ReportCutoff.endOf(day, clock.zone()));
	}

	/** Wraps a hand-built service in the transaction its own annotations declare, as the container does. */
	private OutstandingReportService transactional(OutstandingReportService service) {
		ProxyFactory proxy = new ProxyFactory(service);
		proxy.setProxyTargetClass(true);
		proxy.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
		return (OutstandingReportService) proxy.getProxy();
	}

	private interface Action {

		void run() throws Exception;
	}

	private static void inAnotherThread(Action action) {
		CompletableFuture.runAsync(() -> {
			try {
				action.run();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}).join();
	}

	private void on(LocalDate date) {
		fixedClock().setDate(date);
	}

	// -------------------------------------------------------------------------------------------------------
	// Fixture actions over HTTP
	// -------------------------------------------------------------------------------------------------------

	private UUID activateContract() throws Exception {
		UUID contractId = createDraft();
		MvcResult activated = mockMvc.perform(post("/api/v1/contracts/" + contractId + "/activate")
				.header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"version\":0}")).andReturn();
		assertThat(activated.getResponse().getStatus()).as(body(activated)).isEqualTo(200);
		return contractId;
	}

	private UUID createDraft() throws Exception {
		fixtureNo++;
		String suffix = String.format("%02d", fixtureNo);
		String createBody = "{"
				+ "\"customer\":{\"full_name\":\"Budi Santoso\",\"nik\":\"31710125019000" + suffix
				+ "\",\"phone\":\"081234567" + suffix + "\",\"address\":\"Jakarta\"},"
				+ "\"asset\":{\"asset_type\":\"MOTORCYCLE\",\"brand\":\"Honda\",\"model\":\"Beat\","
				+ "\"plate_no\":\"B12" + suffix + "XY\"},"
				+ "\"asset_price\":20000000.00,\"down_payment\":4000000.00,\"tenor_months\":12,"
				+ "\"interest_scheme\":\"FLAT\",\"interest_rate\":0.0150,"
				+ "\"planned_start_date\":\"" + START + "\"}";
		MvcResult created = mockMvc.perform(post("/api/v1/contracts")
				.header("Authorization", "Bearer " + token)
				.header("Idempotency-Key", "create-" + UUID.randomUUID())
				.contentType(MediaType.APPLICATION_JSON)
				.content(createBody)).andReturn();
		assertThat(created.getResponse().getStatus()).as(body(created)).isEqualTo(201);
		return UUID.fromString(data(created).get("id").asString());
	}

	private MvcResult pay(UUID contractId, String key, String amount) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/payments")
				.header("Authorization", "Bearer " + token)
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"contract_id\":\"" + contractId + "\",\"amount\":" + amount + ",\"channel\":\"CASH\"}"))
				.andReturn();
		assertThat(result.getResponse().getStatus()).as(body(result)).isEqualTo(201);
		return result;
	}

	private UUID paymentId(MvcResult payment) throws Exception {
		return UUID.fromString(data(payment).get("id").asString());
	}

	private void voidPayment(UUID paymentId) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/payments/" + paymentId + "/void")
				.header("Authorization", "Bearer " + token)
				.header("Idempotency-Key", "void-" + paymentId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"reason\":\"wrong amount\"}")).andReturn();
		assertThat(result.getResponse().getStatus()).as(body(result)).isEqualTo(200);
	}

	private void reducePenalty(UUID contractId, UUID installmentId, BigDecimal amount) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/penalty-adjustments")
				.header("Authorization", "Bearer " + token)
				.header("Idempotency-Key", UUID.randomUUID().toString())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"contract_id\":\"" + contractId + "\",\"installment_id\":\"" + installmentId
						+ "\",\"adjustment_type\":\"REDUCE\",\"amount\":" + amount.toPlainString()
						+ ",\"reason\":\"goodwill\"}"))
				.andReturn();
		assertThat(result.getResponse().getStatus()).as(body(result)).isBetween(200, 299);
	}

	private void applyCredit(UUID contractId) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/contracts/" + contractId + "/credit/apply")
				.header("Authorization", "Bearer " + token)
				.header("Idempotency-Key", "credit-" + UUID.randomUUID())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}")).andReturn();
		assertThat(result.getResponse().getStatus()).as(body(result)).isBetween(200, 299);
	}

	private UUID settle(UUID contractId) throws Exception {
		MvcResult quote = mockMvc.perform(post("/api/v1/settlements/quote")
				.header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"contract_id\":\"" + contractId + "\"}")).andReturn();
		assertThat(quote.getResponse().getStatus()).as(body(quote)).isEqualTo(200);
		String quoteId = data(quote).get("quote_id").asString();
		MvcResult executed = mockMvc.perform(post("/api/v1/settlements")
				.header("Authorization", "Bearer " + token)
				.header("Idempotency-Key", "settle-" + contractId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"quote_id\":\"" + quoteId + "\"}")).andReturn();
		assertThat(executed.getResponse().getStatus()).as(body(executed)).isEqualTo(201);
		return jdbc.queryForObject("select id from settlement where contract_id = ?", UUID.class, contractId);
	}

	private void writeOff(UUID contractId) throws Exception {
		long version = jdbc.queryForObject("select version from contract where id = ?", Long.class, contractId);
		MvcResult result = mockMvc.perform(post("/api/v1/contracts/" + contractId + "/write-off")
				.header("Authorization", "Bearer " + token)
				.header("Idempotency-Key", "write-off-" + contractId)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of("reason", "uncollectible", "version", version))))
				.andReturn();
		assertThat(result.getResponse().getStatus()).as(body(result)).isEqualTo(201);
	}

	// -------------------------------------------------------------------------------------------------------
	// Reads
	// -------------------------------------------------------------------------------------------------------

	private UUID installmentId(UUID contractId, int periodNo) {
		return jdbc.queryForObject("select id from installment where contract_id = ? and period_no = ?",
				UUID.class, contractId, periodNo);
	}

	private BigDecimal installmentAmount(UUID contractId, int periodNo, String column) {
		return jdbc.queryForObject("select " + column + " from installment where contract_id = ? and period_no = ?",
				BigDecimal.class, contractId, periodNo);
	}

	private JsonNode data(MvcResult result) throws Exception {
		return objectMapper.readTree(result.getResponse().getContentAsString()).get("data");
	}

	private static String body(MvcResult result) throws Exception {
		return result.getResponse().getStatus() + ": " + result.getResponse().getContentAsString();
	}

	private FixedClock fixedClock() {
		return (FixedClock) clock;
	}

	private void truncateDomainTables() {
		jdbc.execute("""
				TRUNCATE TABLE
					document_number_counter, refresh_token, idempotency_keys, job_run,
					reconciliation_exception, outbox_events, contract_lifecycle_event,
					settlement_credit_application, settlement_allocation, penalty_adjustment, penalty_accrual,
					contract_credit_application, contract_credit, payment_allocation, payment,
					settlement_quote, settlement, installment, journal_line, journal_entry,
					contract, asset, customer
				CASCADE""");
	}
}
