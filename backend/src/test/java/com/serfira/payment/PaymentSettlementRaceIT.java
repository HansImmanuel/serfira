package com.serfira.payment;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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
import com.serfira.contract.application.ContractLockPort;
import com.serfira.contract.domain.AssetType;
import com.serfira.contract.domain.InterestScheme;
import com.serfira.payment.api.PaymentRequest;
import com.serfira.payment.application.PaymentApplicationService;
import com.serfira.payment.domain.PaymentChannel;
import com.serfira.settlement.SettlementQuoteClockTestConfiguration;
import com.serfira.settlement.api.SettlementExecutionRequest;
import com.serfira.settlement.application.SettlementExecutionCommandService;
import com.serfira.shared.audit.AuditContext;
import com.serfira.shared.clock.Clock;
import com.serfira.shared.clock.FixedClock;
import com.serfira.support.FixtureJdbc;
import com.serfira.support.TestJwts;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * A payment that is entirely excess writes no installment and no contract row: it only books an AVAILABLE
 * {@code contract_credit}. A settlement execution racing it must still see that credit, because a settlement
 * consumes all of a contract's available credit and then closes the contract. Both use cases therefore serialize
 * on the contract row: whichever runs second sees what the first committed, so a CLOSED contract never carries
 * AVAILABLE credit.
 */
@Import({TestcontainersConfiguration.class, SettlementQuoteClockTestConfiguration.class})
@SpringBootTest
@AutoConfigureMockMvc
class PaymentSettlementRaceIT {

	private static final UUID SYSTEM_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
	private static final LocalDate START = LocalDate.of(2026, 1, 15);
	/** After period 5's due date (2026-06-15) and before period 6's: nothing is due, so a payment is all excess. */
	private static final LocalDate BETWEEN_DUE_DATES = LocalDate.of(2026, 6, 20);
	private static final BigDecimal EXCESS = new BigDecimal("100000.00");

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
	AuditContext auditContext;

	@Autowired
	ContractCommandService contracts;

	@Autowired
	PaymentApplicationService payments;

	@Autowired
	SettlementExecutionCommandService settlements;

	@Autowired
	ContractLockPort contractLock;

	private String adminToken;
	private UUID contractId;

	@BeforeEach
	void seedActor() {
		truncateDomainTables();
		jdbc.update("delete from app_user where id <> ?", SYSTEM_USER_ID);
		UUID actorId = jdbc.queryForObject("""
				insert into app_user (username, password_hash, full_name, role, is_active, created_at, updated_at)
					values (?, 'test-hash', 'Payment Settlement Race IT Actor', 'ADMIN_OPERASIONAL', TRUE,
						clock_timestamp(), clock_timestamp())
					returning id""", UUID.class, "pay-settle-race-it-" + UUID.randomUUID());
		adminToken = TestJwts.forRoles(actorId, "ADMIN_OPERASIONAL");
		fixedClock().setDate(SettlementQuoteClockTestConfiguration.BUSINESS_DATE);
	}

	@AfterEach
	void leaveCleanSharedDatabase() {
		truncateDomainTables();
	}

	@Test
	void anUncommittedExcessPaymentMakesASettlementWaitAndThenFailAsStale() throws Exception {
		activateAndPayPeriodsOneToFive();
		UUID quoteId = quote();

		HeldTransaction payment = hold(() -> payments.create("pay-excess-held",
				new PaymentRequest(contractId, EXCESS, PaymentChannel.CASH)));
		CompletableFuture<MvcResult> settlement;
		try {
			settlement = CompletableFuture.supplyAsync(() -> execute(quoteId, "settle-held"));
			awaitBlockedBy(payment);
			assertThat(settlement).as("settlement must wait for the uncommitted payment").isNotDone();
		}
		finally {
			payment.commit();
		}
		MvcResult settled = settlement.get(30, TimeUnit.SECONDS);

		assertThat(settled.getResponse().getStatus()).as(settled.getResponse().getContentAsString()).isEqualTo(409);
		assertThat(errorCode(settled)).isEqualTo("STALE_SETTLEMENT_QUOTE");
		assertThat(contractStatus()).isEqualTo("ACTIVE");
		assertThat(availableCredit()).isEqualByComparingTo(EXCESS);
	}

	@Test
	void anUncommittedSettlementMakesAPaymentWaitAndThenRejectsIt() throws Exception {
		activateAndPayPeriodsOneToFive();
		UUID quoteId = quote();

		HeldTransaction settlement = hold(() -> settlements.execute("settle-held",
				new SettlementExecutionRequest(quoteId)));
		CompletableFuture<MvcResult> payment;
		try {
			payment = CompletableFuture.supplyAsync(() -> payResult(EXCESS, "pay-held"));
			awaitBlockedBy(settlement);
			assertThat(payment).as("payment must wait for the uncommitted settlement").isNotDone();
		}
		finally {
			settlement.commit();
		}
		MvcResult paid = payment.get(30, TimeUnit.SECONDS);

		assertThat(paid.getResponse().getStatus()).as(paid.getResponse().getContentAsString()).isEqualTo(409);
		assertThat(errorCode(paid)).isEqualTo("CONTRACT_STATE_INVALID");
		assertThat(contractStatus()).isEqualTo("CLOSED");
		assertThat(availableCredit()).isEqualByComparingTo(BigDecimal.ZERO);
	}

	@Test
	void aSettlementThatWaitedPastTheQuoteExpiryIsRejectedAsExpired() throws Exception {
		activateAndPayPeriodsOneToFive();
		UUID quoteId = quote();

		// A payment that holds the contract lock and then changes nothing: the settlement's re-pricing still
		// matches the quote afterwards, so only the expiry check can stop it.
		HeldTransaction payment = hold(() -> contractLock.lockForPayment(contractId));
		CompletableFuture<MvcResult> settlement;
		try {
			settlement = CompletableFuture.supplyAsync(() -> execute(quoteId, "settle-after-expiry"));
			awaitBlockedBy(payment);
			// The quote is valid for 15 minutes; it expires while the settlement waits for the lock.
			fixedClock().advanceBy(Duration.ofMinutes(16));
		}
		finally {
			payment.commit();
		}
		MvcResult settled = settlement.get(30, TimeUnit.SECONDS);

		assertThat(settled.getResponse().getStatus()).as(settled.getResponse().getContentAsString()).isEqualTo(409);
		assertThat(errorCode(settled)).isEqualTo("SETTLEMENT_QUOTE_EXPIRED");
		assertThat(contractStatus()).isEqualTo("ACTIVE");
	}

	@Test
	void aSecondExecutionThatWaitedForTheFirstIsRejectedAsAlreadyExecuted() throws Exception {
		activateAndPayPeriodsOneToFive();
		UUID quoteId = quote();

		HeldTransaction first = hold(() -> settlements.execute("settle-first",
				new SettlementExecutionRequest(quoteId)));
		CompletableFuture<MvcResult> second;
		try {
			second = CompletableFuture.supplyAsync(() -> execute(quoteId, "settle-second"));
			awaitBlockedBy(first);
		}
		finally {
			first.commit();
		}
		MvcResult result = second.get(30, TimeUnit.SECONDS);

		assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(409);
		assertThat(errorCode(result)).isEqualTo("SETTLEMENT_QUOTE_ALREADY_EXECUTED");
		assertThat(jdbc.queryForObject("select count(*) from settlement where quote_id = ?", Long.class, quoteId))
				.isEqualTo(1L);
	}

	@Test
	void paymentLocksOnTheSameContractDoNotWaitForEachOther() throws Exception {
		activateAndPayPeriodsOneToFive();

		HeldTransaction holder = hold(() -> contractLock.lockForPayment(contractId));
		CompletableFuture<Void> exclusive;
		try {
			CompletableFuture<Void> second = CompletableFuture.runAsync(() -> tx.executeWithoutResult(
					status -> contractLock.lockForPayment(contractId)));
			second.get(5, TimeUnit.SECONDS);

			exclusive = CompletableFuture.runAsync(() -> tx.executeWithoutResult(
					status -> contractLock.lockForSettlement(contractId)));
			awaitBlockedBy(holder);
			assertThat(exclusive).as("a settlement lock must wait for a held payment lock").isNotDone();
		}
		finally {
			holder.commit();
		}
		exclusive.get(10, TimeUnit.SECONDS);
	}

	@Test
	void aSettlementLockDoesNotBlockForeignKeyChecksOnTheContract() throws Exception {
		activateAndPayPeriodsOneToFive();

		// A row inserted with a foreign key to the contract (a settlement quote, a payment) takes FOR KEY SHARE on
		// it. The settlement lock must not block that, or a quote inserting its row while a settlement holds the
		// contract could deadlock with it.
		HeldTransaction settlement = hold(() -> contractLock.lockForSettlement(contractId));
		try {
			UUID locked = tx.execute(status -> jdbc.queryForObject(
					"select id from contract where id = ? for key share nowait", UUID.class, contractId));
			assertThat(locked).isEqualTo(contractId);
		}
		finally {
			settlement.commit();
		}
	}

	@RepeatedTest(5)
	void anExcessPaymentAndASettlementRacingNeverLeaveAvailableCreditOnAClosedContract() throws Exception {
		activateAndPayPeriodsOneToFive();
		UUID quoteId = quote();

		List<MvcResult> results = race(
				() -> execute(quoteId, "settle-race"),
				() -> payResult(EXCESS, "pay-race"));
		MvcResult settled = results.get(0);
		MvcResult paid = results.get(1);

		int settleStatus = settled.getResponse().getStatus();
		int payStatus = paid.getResponse().getStatus();
		assertThat(settleStatus == 201 && payStatus == 201).as("both committed").isFalse();
		if (settleStatus == 201) {
			assertThat(payStatus).as(paid.getResponse().getContentAsString()).isEqualTo(409);
			assertThat(errorCode(paid)).isEqualTo("CONTRACT_STATE_INVALID");
			assertThat(contractStatus()).isEqualTo("CLOSED");
		}
		else {
			assertThat(settleStatus).as(settled.getResponse().getContentAsString()).isEqualTo(409);
			assertThat(errorCode(settled)).isEqualTo("STALE_SETTLEMENT_QUOTE");
			assertThat(payStatus).as(paid.getResponse().getContentAsString()).isEqualTo(201);
			assertThat(contractStatus()).isEqualTo("ACTIVE");
		}
		if ("CLOSED".equals(contractStatus())) {
			assertThat(availableCredit()).as("AVAILABLE credit on a CLOSED contract").isEqualByComparingTo(
					BigDecimal.ZERO);
		}
	}

	// --- helpers ---------------------------------------------------------------------------------------

	/** A transaction kept open on another thread, with the PostgreSQL backend that runs it. */
	private record HeldTransaction(int backendPid, CountDownLatch release, CompletableFuture<Void> done) {

		void commit() throws Exception {
			release.countDown();
			done.get(10, TimeUnit.SECONDS);
		}
	}

	/** Runs {@code work} in a transaction as the SYSTEM actor and keeps it open until {@code commit()}. */
	private HeldTransaction hold(Runnable work) throws Exception {
		CountDownLatch ready = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		AtomicInteger pid = new AtomicInteger();
		CompletableFuture<Void> done = CompletableFuture.runAsync(() -> auditContext.runAs(SYSTEM_USER_ID,
				() -> tx.executeWithoutResult(status -> {
					work.run();
					// JdbcTemplate joins the JPA transaction's connection, so this is the backend holding the locks.
					pid.set(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
					ready.countDown();
					await(release);
				})));
		assertThat(ready.await(10, TimeUnit.SECONDS)).as("held transaction did not start").isTrue();
		return new HeldTransaction(pid.get(), release, done);
	}

	/**
	 * Waits until PostgreSQL reports some other backend blocked by {@code holder}'s backend. This is the evidence
	 * that the contender is waiting on the holder's lock, not merely slow to start.
	 */
	private void awaitBlockedBy(HeldTransaction holder) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (System.nanoTime() < deadline) {
			Integer blocked = jdbc.queryForObject(
					"select count(*) from pg_stat_activity where ? = any(pg_blocking_pids(pid))", Integer.class,
					holder.backendPid());
			if (blocked != null && blocked > 0) {
				return;
			}
			Thread.sleep(50);
		}
		throw new AssertionError("no backend became blocked by the held transaction (pid " + holder.backendPid() + ")");
	}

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

	/** Activates a 36-month contract, pays periods 1–5 on their due dates, then moves to a day nothing is due. */
	private void activateAndPayPeriodsOneToFive() throws Exception {
		var draft = contracts.create("payment-settlement-race-" + UUID.randomUUID(),
				new CreateContractRequest(
						new CreateCustomerRequest("Budi Santoso", "3171012501900001", "08123456789", "Jakarta"),
						new CreateAssetRequest(AssetType.CAR, "Toyota", "Avanza", null, "B9151XY"),
						new BigDecimal("150000000.00"), new BigDecimal("0.00"), 36, InterestScheme.EFFECTIVE,
						new BigDecimal("0.0075"), START));
		contracts.activate(draft.id(), null);
		contractId = draft.id();
		for (int period = 1; period <= 5; period++) {
			fixedClock().setDate(START.plusMonths(period));
			MvcResult result = payResult(periodTotal(period), "pay-period-" + period);
			assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString())
					.isEqualTo(201);
		}
		fixedClock().setDate(BETWEEN_DUE_DATES);
	}

	private BigDecimal periodTotal(int period) {
		return jdbc.queryForObject(
				"select principal_amount + interest_amount from installment where contract_id = ? and period_no = ?",
				BigDecimal.class, contractId, period);
	}

	private MvcResult payResult(BigDecimal amount, String key) {
		try {
			return mockMvc.perform(post("/api/v1/payments")
							.header("Authorization", "Bearer " + adminToken)
							.header("Idempotency-Key", key)
							.contentType(MediaType.APPLICATION_JSON)
							.content("{\"contract_id\":\"" + contractId + "\",\"amount\":\"" + amount.toPlainString()
									+ "\",\"channel\":\"CASH\"}"))
					.andReturn();
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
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

	private String contractStatus() {
		return jdbc.queryForObject("select status from contract where id = ?", String.class, contractId);
	}

	/** Σ remaining balance of the contract's AVAILABLE credits (amount − every application against it). */
	private BigDecimal availableCredit() {
		return jdbc.queryForObject("""
				select coalesce(sum(c.amount
						- coalesce((select sum(a.amount) from contract_credit_application a where a.credit_id = c.id), 0)
						- coalesce((select sum(s.amount) from settlement_credit_application s where s.contract_credit_id = c.id), 0)),
					0)
				from contract_credit c
				where c.contract_id = ? and c.status = 'AVAILABLE'""", BigDecimal.class, contractId);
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
