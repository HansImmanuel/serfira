package com.serfira.contract;

import com.serfira.TestcontainersConfiguration;
import com.serfira.contract.application.HistoricalContract;
import com.serfira.contract.application.HistoricalInstallment;
import com.serfira.contract.application.HistoricalReceivablePort;
import com.serfira.contract.domain.ClosedReason;
import com.serfira.contract.domain.ContractStatus;
import com.serfira.contract.domain.InstallmentBalance;
import com.serfira.penalty.application.EffectivePenaltyPort;
import com.serfira.penalty.application.InstallmentEffectivePenalty;
import com.serfira.payment.PaymentClockTestConfiguration;
import com.serfira.penalty.application.LockedDailyServicingJob;
import com.serfira.shared.clock.Clock;
import com.serfira.shared.clock.FixedClock;
import com.serfira.shared.security.AppRole;
import com.serfira.support.FixtureJdbc;
import com.serfira.support.TestJwts;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The receivable rebuilt from the recorded history must equal the live installment rows at the current
 * instant, for every way an installment is resolved: payment, void, customer credit, penalty accrual and
 * adjustment, settlement and write-off. The contract status rebuilt from the lifecycle events must equal
 * {@code contract.status}, including a MATURITY close that a void undoes.
 *
 * <p>Each step runs at a distinct business date on a fixed clock, so an earlier instant can also be checked:
 * a later event never changes what an earlier instant shows.
 *
 * <p>Every recording timestamp equals the fixed clock's instant, so "now" is read as one second after it. The
 * clock configuration is the payment suites' one, so this class shares their application context; each test
 * sets its own date.
 */
@Import({TestcontainersConfiguration.class, PaymentClockTestConfiguration.class})
@SpringBootTest
@AutoConfigureMockMvc
class HistoricalReceivableParityIT {

	private static final UUID SYSTEM_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
	private static final LocalDate START = LocalDate.of(2026, 1, 31);
	private static final LocalDate FIRST_DUE = LocalDate.of(2026, 2, 28);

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
	HistoricalReceivablePort receivables;

	@Autowired
	EffectivePenaltyPort effectivePenalty;

	private String token;
	private int fixtureNo;

	@BeforeEach
	void resetAndSeedActor() {
		truncateDomainTables();
		jdbc.update("delete from app_user where id <> ?", SYSTEM_USER_ID);
		UUID actorId = jdbc.queryForObject("""
				insert into app_user (username, password_hash, full_name, role, is_active, created_at, updated_at)
					values (?, 'test-hash', 'Parity IT Actor', 'ADMIN_OPERASIONAL', TRUE,
						clock_timestamp(), clock_timestamp())
					returning id""", UUID.class, "parity-it-actor-" + UUID.randomUUID());
		token = TestJwts.forRoles(actorId, AppRole.ADMIN_OPERASIONAL.name());
		fixedClock().setDate(START);
	}

	@AfterEach
	void leaveCleanSharedDatabase() {
		truncateDomainTables();
		jdbc.update("delete from app_user where id <> ?", SYSTEM_USER_ID);
	}

	@Test
	void paymentsPenaltyAdjustmentsAndCreditMatchTheLiveRows() throws Exception {
		UUID contract = activateContract();
		UUID draft = createDraft();
		assertMatchesLiveRows();

		// Due date: the servicing step bills period 1's interest; a partial payment follows.
		on(FIRST_DUE);
		job.run(FIRST_DUE);
		pay(contract, "partial", "1000000.00");
		assertMatchesLiveRows();

		// Late: penalty accrues on period 1, then half of it is reduced.
		LocalDate late = LocalDate.of(2026, 3, 10);
		on(late);
		job.run(late);
		BigDecimal penalty = installmentAmount(contract, 1, "penalty_amount");
		assertThat(penalty).isPositive();
		reducePenalty(contract, installmentId(contract, 1), penalty.divide(BigDecimal.TWO, 2, RoundingMode.DOWN));
		assertMatchesLiveRows();

		// An overpayment resolves period 1 and leaves customer credit, applied once period 2 is billed.
		LocalDate overpaid = LocalDate.of(2026, 3, 20);
		on(overpaid);
		pay(contract, "overpay", "3000000.00");
		LocalDate secondDue = LocalDate.of(2026, 3, 31);
		on(secondDue);
		job.run(secondDue);
		applyCredit(contract);
		assertThat(installmentAmount(contract, 2, "paid_amount")).isPositive();
		assertMatchesLiveRows();

		// The instant before the adjustment and the overpayment still shows only the partial payment.
		HistoricalInstallment period1 = installment(contractAt(contract, endOf(FIRST_DUE)), 1);
		assertThat(period1.paidByCash()).isEqualByComparingTo("1000000.00");
		assertThat(period1.paidByCredit()).isEqualByComparingTo("0.00");
		assertThat(period1.grossPenalty()).isEqualByComparingTo("0.00");
		assertThat(period1.penaltyAdjustment()).isEqualByComparingTo("0.00");

		// The draft is not part of any instant's history.
		assertThat(receivables.contractsAsAt(now())).extracting(HistoricalContract::contractId)
				.containsExactly(contract).doesNotContain(draft);
		// Nothing was activated before the activation was recorded.
		assertThat(receivables.contractsAsAt(START.minusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime()))
				.isEmpty();
	}

	@Test
	void aMaturityCloseAndTheVoidThatUndoesItAreRebuiltFromTheLifecycleEvents() throws Exception {
		UUID contract = activateContract();
		List<Map<String, Object>> schedule = jdbc.queryForList(
				"select due_date, principal_amount, interest_amount from installment where contract_id = ? "
						+ "order by period_no", contract);
		UUID lastPayment = null;
		LocalDate lastDue = null;
		for (Map<String, Object> row : schedule) {
			lastDue = ((java.sql.Date) row.get("due_date")).toLocalDate();
			on(lastDue);
			BigDecimal periodTotal = ((BigDecimal) row.get("principal_amount"))
					.add((BigDecimal) row.get("interest_amount"));
			lastPayment = paymentId(pay(contract, "maturity-" + lastDue, periodTotal.toPlainString()));
		}
		assertThat(contractStatus(contract)).isEqualTo("CLOSED");
		assertMatchesLiveRows();
		assertThat(lastEvent(contract)).containsEntry("event_type", "CLOSED")
				.containsEntry("closed_reason", "MATURITY")
				.containsEntry("cause_type", "PAYMENT")
				.containsEntry("cause_id", lastPayment);

		LocalDate voidDay = lastDue.plusDays(1);
		on(voidDay);
		voidPayment(lastPayment);
		assertThat(contractStatus(contract)).isEqualTo("ACTIVE");
		assertMatchesLiveRows();
		assertThat(lastEvent(contract)).containsEntry("event_type", "REOPENED")
				.containsEntry("cause_type", "PAYMENT_VOID")
				.containsEntry("cause_id", lastPayment);

		// The day of the last payment still shows the contract matured and the payment counted.
		HistoricalContract matured = contractAt(contract, endOf(lastDue));
		assertThat(matured.status()).isEqualTo(ContractStatus.CLOSED);
		assertThat(matured.closedReason()).isEqualTo(ClosedReason.MATURITY);
		assertThat(matured.installments()).allSatisfy(installment ->
				assertThat(installment.balance().outstanding()).isEqualByComparingTo("0.00"));
		// From the void on, the contract is active again and the last period is owed.
		HistoricalContract reopened = contractAt(contract, endOf(voidDay));
		assertThat(reopened.status()).isEqualTo(ContractStatus.ACTIVE);
		assertThat(reopened.closedReason()).isNull();
		assertThat(installment(reopened, schedule.size()).balance().outstanding()).isPositive();
	}

	@Test
	void aSettlementIsRebuiltFromItsAllocationsAndExecutionInstant() throws Exception {
		UUID contract = activateContract();
		on(FIRST_DUE);
		pay(contract, "first", "1573333.33");
		LocalDate settleDay = LocalDate.of(2026, 3, 15);
		on(settleDay);
		UUID settlementId = settle(contract);
		assertThat(contractStatus(contract)).isEqualTo("CLOSED");
		assertMatchesLiveRows();
		assertThat(lastEvent(contract)).containsEntry("closed_reason", "SETTLEMENT")
				.containsEntry("cause_type", "SETTLEMENT")
				.containsEntry("cause_id", settlementId);

		HistoricalContract before = contractAt(contract, endOf(settleDay.minusDays(1)));
		assertThat(before.status()).isEqualTo(ContractStatus.ACTIVE);
		assertThat(before.installments()).allSatisfy(installment ->
				assertThat(installment.settled()).isEqualByComparingTo("0.00"));
		HistoricalContract after = contractAt(contract, endOf(settleDay));
		assertThat(after.status()).isEqualTo(ContractStatus.CLOSED);
		assertThat(after.installments().stream().map(HistoricalInstallment::settled)
				.reduce(BigDecimal.ZERO, BigDecimal::add)).isPositive();
	}

	@Test
	void aWriteOffIsRebuiltFromItsOneShotRecordAndAgreesWithItsJournal() throws Exception {
		UUID contract = activateContract();
		LocalDate servicing = LocalDate.of(2026, 4, 15);
		on(servicing);
		job.run(servicing);
		LocalDate writeOffDay = LocalDate.of(2026, 4, 20);
		on(writeOffDay);
		writeOff(contract);
		assertThat(contractStatus(contract)).isEqualTo("TERMINATED");
		assertMatchesLiveRows();
		assertThat(lastEvent(contract)).containsEntry("event_type", "TERMINATED")
				.containsEntry("cause_type", "WRITE_OFF");

		HistoricalContract after = contractAt(contract, now());
		BigDecimal writtenOff = after.installments().stream().map(HistoricalInstallment::writtenOff)
				.reduce(BigDecimal.ZERO, BigDecimal::add);
		BigDecimal journal = jdbc.queryForObject("""
				select coalesce(sum(line.debit), 0) from journal_line line
					join journal_entry entry on entry.id = line.journal_entry_id
				where entry.ref_type = 'WRITE_OFF' and entry.ref_id = ?
					and line.account_code = 'BIAYA_PENGHAPUSAN_PIUTANG'
				""", BigDecimal.class, contract);
		assertThat(writtenOff).isPositive().isEqualByComparingTo(journal);

		HistoricalContract before = contractAt(contract, endOf(servicing));
		assertThat(before.status()).isEqualTo(ContractStatus.ACTIVE);
		assertThat(before.installments()).allSatisfy(installment ->
				assertThat(installment.writtenOff()).isEqualByComparingTo("0.00"));
	}

	// -------------------------------------------------------------------------------------------------------
	// Parity
	// -------------------------------------------------------------------------------------------------------

	/** Every activated contract and installment at the current instant, compared with the live rows. */
	private void assertMatchesLiveRows() {
		List<HistoricalContract> history = receivables.contractsAsAt(now());
		List<Map<String, Object>> live = jdbc.queryForList(
				"select id, status, closed_reason from contract where status <> 'DRAFT' order by contract_no");
		assertThat(history).extracting(HistoricalContract::contractId)
				.containsExactlyElementsOf(live.stream().map(row -> (UUID) row.get("id")).toList());

		for (int i = 0; i < history.size(); i++) {
			HistoricalContract contract = history.get(i);
			Map<String, Object> row = live.get(i);
			assertThat(contract.status().name()).as("status").isEqualTo(row.get("status"));
			assertThat(contract.closedReason() == null ? null : contract.closedReason().name()).as("closed_reason")
					.isEqualTo(row.get("closed_reason"));

			Map<UUID, BigDecimal> adjustments = new HashMap<>();
			for (InstallmentEffectivePenalty penalty
					: effectivePenalty.loadEffectivePenaltyAnyStatus(contract.contractId()).installments()) {
				adjustments.put(penalty.installmentId(), penalty.adjustment());
			}
			List<Map<String, Object>> installments = jdbc.queryForList("""
					select id, period_no, due_date, principal_amount, recognized_interest_amount, penalty_amount,
						paid_amount, settled_amount, written_off_amount
					from installment where contract_id = ? order by period_no""", contract.contractId());
			assertThat(contract.installments()).hasSize(installments.size());
			for (int j = 0; j < installments.size(); j++) {
				assertInstallmentMatches(contract.installments().get(j), installments.get(j), adjustments);
			}
		}
	}

	private static void assertInstallmentMatches(HistoricalInstallment rebuilt, Map<String, Object> row,
			Map<UUID, BigDecimal> adjustments) {
		String period = "period " + row.get("period_no");
		BigDecimal adjustment = adjustments.getOrDefault((UUID) row.get("id"), BigDecimal.ZERO);
		assertThat(rebuilt.installmentId()).as(period).isEqualTo(row.get("id"));
		assertThat(rebuilt.dueDate()).as(period).isEqualTo(((java.sql.Date) row.get("due_date")).toLocalDate());
		assertThat(rebuilt.principal()).as(period + " principal").isEqualByComparingTo(money(row, "principal_amount"));
		assertThat(rebuilt.recognizedInterest()).as(period + " recognized interest")
				.isEqualByComparingTo(money(row, "recognized_interest_amount"));
		assertThat(rebuilt.grossPenalty()).as(period + " penalty").isEqualByComparingTo(money(row, "penalty_amount"));
		assertThat(rebuilt.penaltyAdjustment()).as(period + " adjustment").isEqualByComparingTo(adjustment);
		assertThat(rebuilt.paid()).as(period + " paid").isEqualByComparingTo(money(row, "paid_amount"));
		assertThat(rebuilt.settled()).as(period + " settled").isEqualByComparingTo(money(row, "settled_amount"));
		assertThat(rebuilt.writtenOff()).as(period + " written off")
				.isEqualByComparingTo(money(row, "written_off_amount"));

		InstallmentBalance live = InstallmentBalance.of(money(row, "principal_amount"),
				money(row, "recognized_interest_amount"), money(row, "penalty_amount"), adjustment,
				money(row, "paid_amount"), money(row, "settled_amount"), money(row, "written_off_amount"));
		assertThat(rebuilt.balance().recognizedTotal()).as(period + " recognized total")
				.isEqualByComparingTo(live.recognizedTotal());
		assertThat(rebuilt.balance().outstanding()).as(period + " outstanding")
				.isEqualByComparingTo(live.outstanding());
	}

	private static BigDecimal money(Map<String, Object> row, String column) {
		return (BigDecimal) row.get(column);
	}

	// -------------------------------------------------------------------------------------------------------
	// Time
	// -------------------------------------------------------------------------------------------------------

	private void on(LocalDate date) {
		fixedClock().setDate(date);
	}

	/** One second after the fixed clock's instant, so the events stamped at that instant count. */
	private OffsetDateTime now() {
		return clock.now().plusSeconds(1);
	}

	/** The end of a business day: the start of the next one in the business zone. */
	private OffsetDateTime endOf(LocalDate date) {
		return date.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime();
	}

	private HistoricalContract contractAt(UUID contractId, OffsetDateTime before) {
		return receivables.contractsAsAt(before).stream()
				.filter(contract -> contract.contractId().equals(contractId))
				.findFirst()
				.orElseThrow();
	}

	private static HistoricalInstallment installment(HistoricalContract contract, int periodNo) {
		return contract.installments().stream()
				.filter(installment -> installment.periodNo() == periodNo)
				.findFirst()
				.orElseThrow();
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

	private String contractStatus(UUID contractId) {
		return jdbc.queryForObject("select status from contract where id = ?", String.class, contractId);
	}

	private Map<String, Object> lastEvent(UUID contractId) {
		return jdbc.queryForMap("""
				select event_type, closed_reason, cause_type, cause_id from contract_lifecycle_event
				where contract_id = ? order by sequence_no desc limit 1""", contractId);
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
