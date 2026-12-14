package com.serfira.payment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import com.serfira.TestcontainersConfiguration;
import com.serfira.contract.api.CreateAssetRequest;
import com.serfira.contract.api.CreateContractRequest;
import com.serfira.contract.api.CreateCustomerRequest;
import com.serfira.contract.application.ContractCommandService;
import com.serfira.contract.application.PaymentVoidPort;
import com.serfira.contract.domain.AssetType;
import com.serfira.contract.domain.InterestScheme;
import com.serfira.settlement.SettlementQuoteClockTestConfiguration;
import com.serfira.shared.clock.Clock;
import com.serfira.shared.clock.FixedClock;
import com.serfira.support.FixtureJdbc;
import com.serfira.support.TestJwts;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * A payment void and a transaction that closes the same contract (settlement execution, a final payment's
 * MATURITY close) serialize on the contract row (ADR-020 D5): whichever commits second sees the first one's
 * committed result, so a CLOSED contract never carries a voided payment's reopened receivable.
 */
@Import({TestcontainersConfiguration.class, SettlementQuoteClockTestConfiguration.class})
@SpringBootTest
@AutoConfigureMockMvc
class PaymentVoidCloserRaceIT {

	private static final UUID SYSTEM_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
	private static final LocalDate START = LocalDate.of(2026, 1, 15);
	private static final LocalDate SETTLEMENT_DATE = LocalDate.of(2026, 7, 15); // period 6 due date

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JdbcTemplate jdbc;

	/** Owner-role connection, for the TRUNCATE cleanup the application role may not run. */
	@Autowired
	@FixtureJdbc
	JdbcTemplate ownerJdbc;

	@Autowired
	TransactionTemplate tx;

	@Autowired
	ObjectMapper objectMapper;

	@Autowired
	Clock clock;

	@Autowired
	ContractCommandService contracts;

	@Autowired
	PaymentVoidPort voidPort;

	private String adminToken;
	private UUID contractId;

	@BeforeEach
	void seedActor() {
		truncateDomainTables();
		jdbc.update("delete from app_user where id <> ?", SYSTEM_USER_ID);
		UUID actorId = jdbc.queryForObject("""
				insert into app_user (username, password_hash, full_name, role, is_active, created_at, updated_at)
					values (?, 'test-hash', 'Void Race IT Actor', 'ADMIN_OPERASIONAL', TRUE,
						clock_timestamp(), clock_timestamp())
					returning id""", UUID.class, "void-race-it-" + UUID.randomUUID());
		adminToken = TestJwts.forRoles(actorId, "ADMIN_OPERASIONAL");
		fixedClock().setDate(SettlementQuoteClockTestConfiguration.BUSINESS_DATE);
	}

	@AfterEach
	void leaveCleanSharedDatabase() {
		truncateDomainTables();
	}

	@Test
	void aVoidHoldingTheContractMakesAConcurrentSettlementWaitAndThenFailAsStale() throws Exception {
		UUID paymentId = activateAndPayPeriodsOneToFive(36);
		UUID quoteId = quote();
		UUID period5 = installmentId(5);

		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CompletableFuture<Void> voidSide = CompletableFuture.runAsync(() -> tx.executeWithoutResult(status -> {
			voidPort.checkVoidEligibility(contractId, Set.of(period5));
			locked.countDown();
			await(release);
		}));
		assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

		CompletableFuture<MvcResult> settlement = CompletableFuture.supplyAsync(() -> execute(quoteId, "settle-held"));
		Thread.sleep(1_000);
		assertThat(settlement).as("settlement must wait for the void's contract lock").isNotDone();

		release.countDown();
		voidSide.get(10, TimeUnit.SECONDS);
		MvcResult settled = settlement.get(30, TimeUnit.SECONDS);

		assertThat(settled.getResponse().getStatus()).as(settled.getResponse().getContentAsString()).isEqualTo(409);
		assertThat(errorCode(settled)).isEqualTo("STALE_SETTLEMENT_QUOTE");
		assertThat(contractStatus()).isEqualTo("ACTIVE");
		assertThat(paymentStatus(paymentId)).isEqualTo("POSTED");
	}

	@RepeatedTest(5)
	void aVoidAndASettlementRacingNeverBothCommit() throws Exception {
		UUID paymentId = activateAndPayPeriodsOneToFive(36);
		UUID quoteId = quote();

		List<MvcResult> results = race(
				() -> execute(quoteId, "settle-race"),
				() -> voidPayment(paymentId, "void-race"));
		MvcResult settled = results.get(0);
		MvcResult voided = results.get(1);

		int settleStatus = settled.getResponse().getStatus();
		int voidStatus = voided.getResponse().getStatus();
		assertThat(settleStatus == 201 && voidStatus == 200).as("both committed").isFalse();
		if (settleStatus == 201) {
			assertThat(voidStatus).as(voided.getResponse().getContentAsString()).isEqualTo(409);
			assertThat(errorCode(voided)).isEqualTo("PAYMENT_NOT_VOIDABLE");
			assertThat(contractStatus()).isEqualTo("CLOSED");
			assertThat(paymentStatus(paymentId)).isEqualTo("POSTED");
			assertThat(installmentStatus(5)).isEqualTo("PAID");
		}
		else {
			assertThat(settleStatus).as(settled.getResponse().getContentAsString()).isEqualTo(409);
			assertThat(errorCode(settled)).isEqualTo("STALE_SETTLEMENT_QUOTE");
			assertThat(voidStatus).as(voided.getResponse().getContentAsString()).isEqualTo(200);
			assertThat(contractStatus()).isEqualTo("ACTIVE");
			assertThat(paymentStatus(paymentId)).isEqualTo("VOIDED");
		}
	}

	@RepeatedTest(5)
	void aVoidAndAMaturityClosingPaymentNeverLeaveAClosedContractWithAnUnpaidInstallment() throws Exception {
		activate(2);
		fixedClock().setDate(START.plusMonths(1));
		UUID firstPayment = pay(periodTotal(1), "pay-period-1");
		fixedClock().setDate(START.plusMonths(2));
		BigDecimal finalAmount = periodTotal(2);

		List<MvcResult> results = race(
				() -> payResult(finalAmount, "pay-final"),
				() -> voidPayment(firstPayment, "void-first"));

		for (MvcResult result : results) {
			assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString())
					.isLessThan(500);
		}
		long unpaid = jdbc.queryForObject(
				"select count(*) from installment where contract_id = ? and status <> 'PAID'", Long.class, contractId);
		if ("CLOSED".equals(contractStatus())) {
			assertThat(unpaid).as("a CLOSED contract with an unpaid installment").isZero();
		}
	}

	// --- helpers ---------------------------------------------------------------------------------------

	/** Starts both calls behind a barrier so their transactions overlap; returns results in call order. */
	private List<MvcResult> race(ThrowingCall first, ThrowingCall second) throws Exception {
		CyclicBarrier barrier = new CyclicBarrier(2);
		CompletableFuture<MvcResult> a = CompletableFuture.supplyAsync(() -> callAfter(barrier, first));
		CompletableFuture<MvcResult> b = CompletableFuture.supplyAsync(() -> callAfter(barrier, second));
		return List.of(a.get(60, TimeUnit.SECONDS), b.get(60, TimeUnit.SECONDS));
	}

	private static MvcResult callAfter(CyclicBarrier barrier, ThrowingCall call) {
		try {
			barrier.await(10, TimeUnit.SECONDS);
			return call.call();
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	@FunctionalInterface
	private interface ThrowingCall {
		MvcResult call() throws Exception;
	}

	private static void await(CountDownLatch latch) {
		try {
			latch.await(30, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	private void activate(int tenorMonths) {
		var draft = contracts.create("void-race-" + UUID.randomUUID(),
				new CreateContractRequest(
						new CreateCustomerRequest("Budi Santoso", "3171012501900001", "08123456789", "Jakarta"),
						new CreateAssetRequest(AssetType.CAR, "Toyota", "Avanza", null, "B9151XY"),
						new BigDecimal("150000000.00"), new BigDecimal("0.00"), tenorMonths, InterestScheme.EFFECTIVE,
						new BigDecimal("0.0075"), START));
		contracts.activate(draft.id(), null);
		contractId = draft.id();
	}

	/** Activates a contract, pays periods 1–5 on their due dates and returns the period-5 payment. */
	private UUID activateAndPayPeriodsOneToFive(int tenorMonths) throws Exception {
		activate(tenorMonths);
		UUID last = null;
		for (int period = 1; period <= 5; period++) {
			fixedClock().setDate(START.plusMonths(period));
			last = pay(periodTotal(period), "pay-period-" + period);
		}
		fixedClock().setDate(SETTLEMENT_DATE);
		return last;
	}

	private BigDecimal periodTotal(int period) {
		return jdbc.queryForObject(
				"select principal_amount + interest_amount from installment where contract_id = ? and period_no = ?",
				BigDecimal.class, contractId, period);
	}

	private UUID pay(BigDecimal amount, String key) throws Exception {
		MvcResult result = payResult(amount, key);
		assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(201);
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

	private UUID quote() throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/settlements/quote")
						.header("Authorization", "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"contract_id\":\"" + contractId + "\"}"))
				.andReturn();
		assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(200);
		return UUID.fromString(data(result).get("quote_id").asString());
	}

	private MvcResult execute(UUID quoteId, String key) {
		try {
			return mockMvc.perform(post("/api/v1/settlements")
							.header("Authorization", "Bearer " + adminToken)
							.header("Idempotency-Key", key)
							.contentType(MediaType.APPLICATION_JSON)
							.content("{\"quote_id\":\"" + quoteId + "\"}"))
					.andReturn();
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private MvcResult voidPayment(UUID paymentId, String key) throws Exception {
		return mockMvc.perform(post("/api/v1/payments/" + paymentId + "/void")
						.header("Authorization", "Bearer " + adminToken)
						.header("Idempotency-Key", key)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"reason\":\"race check\"}"))
				.andReturn();
	}

	private UUID installmentId(int period) {
		return jdbc.queryForObject("select id from installment where contract_id = ? and period_no = ?",
				UUID.class, contractId, period);
	}

	private String installmentStatus(int period) {
		return jdbc.queryForObject("select status from installment where contract_id = ? and period_no = ?",
				String.class, contractId, period);
	}

	private String contractStatus() {
		return jdbc.queryForObject("select status from contract where id = ?", String.class, contractId);
	}

	private String paymentStatus(UUID paymentId) {
		return jdbc.queryForObject("select status from payment where id = ?", String.class, paymentId);
	}

	private JsonNode data(MvcResult result) throws Exception {
		return objectMapper.readTree(result.getResponse().getContentAsString()).get("data");
	}

	private String errorCode(MvcResult result) throws Exception {
		return objectMapper.readTree(result.getResponse().getContentAsString()).get("error").get("code").asString();
	}

	private FixedClock fixedClock() {
		return (FixedClock) clock;
	}

	private void truncateDomainTables() {
		ownerJdbc.execute("""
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
