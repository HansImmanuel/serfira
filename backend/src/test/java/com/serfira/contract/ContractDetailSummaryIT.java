package com.serfira.contract;

import com.serfira.TestcontainersConfiguration;
import com.serfira.contract.api.ContractResponse;
import com.serfira.contract.api.CreateAssetRequest;
import com.serfira.contract.api.CreateContractRequest;
import com.serfira.contract.api.CreateCustomerRequest;
import com.serfira.contract.application.ContractCommandService;
import com.serfira.contract.domain.AssetType;
import com.serfira.contract.domain.InterestScheme;
import com.serfira.shared.clock.Clock;
import com.serfira.shared.clock.FixedClock;
import com.serfira.shared.security.AppRole;
import com.serfira.support.FixtureJdbc;
import com.serfira.support.ReceivableHistoryFixture;
import com.serfira.support.TestJwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The schedule summary on {@code GET /api/v1/contracts/{id}}: installment counts, overdue count, next due date
 * and arrears, computed on the server from the schedule rows.
 *
 * <p>Runs on a fixed business clock (the same configuration as {@link ContractCreditIT}, so the two suites
 * share one application context) because every figure depends on the business date. Resolution amounts are
 * driven through SQL, as {@link InstallmentBalanceIT} does, so each state is set up exactly.
 */
@Import({TestcontainersConfiguration.class, ContractCreditClockTestConfiguration.class})
@SpringBootTest
@AutoConfigureMockMvc
class ContractDetailSummaryIT {

	private static final UUID SYSTEM_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

	/** Principal plus interest of periods 1-11 of the fixture contract (FLAT, 16,000,000 over 12 months). */
	private static final String FULL_INSTALLMENT = "1573333.33";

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
	private String token;
	private UUID contractId;

	@BeforeEach
	void seedActorAndDraftContract() {
		truncateDomainTables();
		jdbc.update("delete from app_user where id <> ?", SYSTEM_USER_ID);
		actorId = jdbc.queryForObject("""
				insert into app_user (username, password_hash, full_name, role, is_active, created_at, updated_at)
					values (?, 'test-hash', 'Summary IT Actor', 'ADMIN_OPERASIONAL', TRUE,
						clock_timestamp(), clock_timestamp())
					returning id""", UUID.class, "summary-it-actor-" + UUID.randomUUID());
		token = TestJwts.forRoles(actorId, AppRole.ADMIN_OPERASIONAL.name());
		fixedClock().setDate(LocalDate.of(2026, 1, 31));

		ContractResponse draft = contracts.create("summary-it-contract-" + UUID.randomUUID(),
				new CreateContractRequest(
						new CreateCustomerRequest("Budi Santoso", "3171012501900001", "08123456789", "Jakarta"),
						new CreateAssetRequest(AssetType.MOTORCYCLE, "Honda", "Beat", null, "B1234XY"),
						new BigDecimal("20000000.00"), new BigDecimal("4000000.00"), 12, InterestScheme.FLAT,
						new BigDecimal("0.0150"), LocalDate.of(2026, 1, 31)));
		contractId = draft.id();
	}

	@AfterEach
	void leaveCleanSharedDatabase() {
		truncateDomainTables();
	}

	@Test
	void aDraftContractHasNoScheduleSoItsSummaryIsNull() throws Exception {
		JsonNode detail = data(getDetail());

		assertThat(detail.get("status").asString()).isEqualTo("DRAFT");
		assertThat(detail.get("summary").isNull()).isTrue();
	}

	@Test
	void aFreshlyActivatedContractHasNothingOverdueAndItsFirstDueDateNext() throws Exception {
		contracts.activate(contractId, null);

		MvcResult result = getDetail();
		JsonNode summary = data(result).get("summary");

		assertThat(summary.get("total_installment_count").asInt()).isEqualTo(12);
		assertThat(summary.get("paid_installment_count").asInt()).isZero();
		assertThat(summary.get("overdue_installment_count").asInt()).isZero();
		assertThat(summary.get("next_due_date").asString()).isEqualTo("2026-02-28");
		// Money is an exact decimal string on the wire, and counts are plain JSON numbers.
		assertThat(result.getResponse().getContentAsString())
				.contains("\"arrears_amount\":\"0.00\"")
				.contains("\"total_installment_count\":12");
	}

	@Test
	void anInstallmentPastItsGracePeriodIsCountedOverdueAndItsOutstandingIsTheArrears() throws Exception {
		contracts.activate(contractId, null);
		// Period 1 (due 28 Feb) is billed and unpaid; period 2 (due 31 Mar) was paid in advance.
		updatePeriod(1, "recognized_interest_amount = interest_amount, status = 'OVERDUE'");
		updatePeriod(2, "recognized_interest_amount = interest_amount, paid_amount = " + FULL_INSTALLMENT
				+ ", status = 'PAID', paid_at = clock_timestamp()");
		// Grace is 3 days, so 4 March is the first overdue day of period 1.
		fixedClock().setDate(LocalDate.of(2026, 3, 4));

		MvcResult result = getDetail();
		JsonNode summary = data(result).get("summary");

		assertThat(summary.get("paid_installment_count").asInt()).isEqualTo(1);
		assertThat(summary.get("overdue_installment_count").asInt()).isEqualTo(1);
		assertThat(summary.get("next_due_date").asString()).isEqualTo("2026-04-30");
		assertThat(result.getResponse().getContentAsString())
				.contains("\"arrears_amount\":\"" + FULL_INSTALLMENT + "\"");
	}

	@Test
	void insideTheGracePeriodTheDueInstallmentIsNotOverdueButIsTheNextDue() throws Exception {
		contracts.activate(contractId, null);
		updatePeriod(1, "recognized_interest_amount = interest_amount");
		fixedClock().setDate(LocalDate.of(2026, 3, 3));

		JsonNode summary = data(getDetail()).get("summary");

		assertThat(summary.get("overdue_installment_count").asInt()).isZero();
		assertThat(decimal(summary, "arrears_amount")).isEqualByComparingTo("0.00");
		assertThat(summary.get("next_due_date").asString()).isEqualTo("2026-02-28");
	}

	@Test
	void arrearsAgreeWithTheAgingReportAndAreNetOfPenaltyAdjustments() throws Exception {
		contracts.activate(contractId, null);
		updatePeriod(1, "recognized_interest_amount = interest_amount, penalty_amount = 10000.00, "
				+ "status = 'OVERDUE'");
		updatePeriod(2, "recognized_interest_amount = interest_amount, status = 'OVERDUE'");
		jdbc.update("""
				insert into penalty_adjustment (installment_id, adjustment_type, amount, reason, approved_by,
					created_at, updated_at)
					values (?, 'REDUCE', 4000.00, 'IT reduction', ?, ?, ?)
				""", installmentId(1), actorId, clock.now(), clock.now());
		// The aging report reads the recorded history, so the billing and the accrual exist as events too.
		for (int period = 1; period <= 2; period++) {
			BigDecimal interest = jdbc.queryForObject("select interest_amount from installment where id = ?",
					BigDecimal.class, installmentId(period));
			ReceivableHistoryFixture.recordBilledInterest(jdbc, installmentId(period), interest, clock.now());
		}
		ReceivableHistoryFixture.recordPenaltyAccrual(jdbc, installmentId(1), new BigDecimal("10000.00"),
				clock.today(), clock.now());
		fixedClock().setDate(LocalDate.of(2026, 4, 10));

		JsonNode summary = data(getDetail()).get("summary");
		JsonNode agingRow = data(getAging()).get("contracts").get("content").get(0);
		JsonNode buckets = agingRow.get("buckets");
		BigDecimal agingOverdue = decimal(buckets, "total_outstanding").subtract(decimal(buckets, "current"));

		// 1,573,333.33 + 10,000.00 penalty − 4,000.00 reduction, plus period 2's 1,573,333.33.
		assertThat(decimal(summary, "arrears_amount")).isEqualByComparingTo("3152666.66");
		assertThat(decimal(summary, "arrears_amount")).isEqualByComparingTo(agingOverdue);
		assertThat(summary.get("overdue_installment_count").asInt()).isEqualTo(2);
		assertThat(summary.get("next_due_date").asString()).isEqualTo("2026-04-30");
	}

	@Test
	void aFullyPaidContractReportsEveryInstallmentPaidAndNoNextDueDate() throws Exception {
		contracts.activate(contractId, null);
		jdbc.update("""
				update installment
					set recognized_interest_amount = interest_amount,
						paid_amount = principal_amount + interest_amount,
						status = 'PAID', paid_at = clock_timestamp()
					where contract_id = ?""", contractId);
		fixedClock().setDate(LocalDate.of(2027, 2, 15));

		MvcResult result = getDetail();
		JsonNode summary = data(result).get("summary");

		assertThat(summary.get("total_installment_count").asInt()).isEqualTo(12);
		assertThat(summary.get("paid_installment_count").asInt()).isEqualTo(12);
		assertThat(summary.get("overdue_installment_count").asInt()).isZero();
		assertThat(summary.get("next_due_date").isNull()).isTrue();
		assertThat(result.getResponse().getContentAsString()).contains("\"arrears_amount\":\"0.00\"");
	}

	private MvcResult getDetail() throws Exception {
		return getOk("/api/v1/contracts/" + contractId);
	}

	private MvcResult getAging() throws Exception {
		return getOk("/api/v1/reports/aging");
	}

	private MvcResult getOk(String path) throws Exception {
		MvcResult result = mockMvc.perform(get(path).header("Authorization", "Bearer " + token)).andReturn();
		assertThat(result.getResponse().getStatus())
				.as("GET %s returned %s", path, result.getResponse().getContentAsString())
				.isEqualTo(200);
		return result;
	}

	private JsonNode data(MvcResult result) throws Exception {
		return objectMapper.readTree(result.getResponse().getContentAsString()).get("data");
	}

	private UUID installmentId(int periodNo) {
		return jdbc.queryForObject("select id from installment where contract_id = ? and period_no = ?",
				UUID.class, contractId, periodNo);
	}

	/** Test-only SQL: sets a period's resolution state directly so each scenario is exact. */
	private void updatePeriod(int periodNo, String assignments) {
		jdbc.update("update installment set " + assignments + " where contract_id = ? and period_no = ?",
				contractId, periodNo);
	}

	private static BigDecimal decimal(JsonNode node, String field) {
		return new BigDecimal(node.get(field).asString());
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
}
