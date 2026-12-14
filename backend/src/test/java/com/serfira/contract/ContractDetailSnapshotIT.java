package com.serfira.contract;

import com.serfira.TestcontainersConfiguration;
import com.serfira.contract.api.ContractResponse;
import com.serfira.contract.api.CreateAssetRequest;
import com.serfira.contract.api.CreateContractRequest;
import com.serfira.contract.api.CreateCustomerRequest;
import com.serfira.contract.application.ContractCommandService;
import com.serfira.contract.application.InstallmentBillingPort;
import com.serfira.contract.application.InstallmentPenaltyPort;
import com.serfira.contract.application.InstallmentPenaltyService;
import com.serfira.contract.application.InstallmentPenaltySnapshot;
import com.serfira.contract.domain.AssetType;
import com.serfira.contract.domain.InterestScheme;
import com.serfira.penalty.application.PenaltyAccrualPort;
import com.serfira.penalty.application.PenaltyAdjustmentRetryingService;
import com.serfira.penalty.domain.PenaltyAdjustmentType;
import com.serfira.shared.audit.AuditContext;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * {@code GET /api/v1/contracts/{id}} builds its outstanding and schedule summary from one PostgreSQL snapshot.
 *
 * <p>The detail read issues several statements: the contract, its outstanding totals, the schedule, the gross
 * penalty snapshot, then the penalty adjustment, paid-penalty and credit-funded sums. Under READ COMMITTED each
 * statement sees whatever has committed by the time it runs, so a waiver committed between the schedule read
 * and the adjustment read would be half-applied to the response. A blocking decorator over
 * {@link InstallmentPenaltyPort} parks the read right after the gross penalty snapshot, which is the statement
 * immediately before the adjustment sums, while a real waiver commits from another thread. The parked read must
 * still answer from its own snapshot; the next read sees the waiver.
 */
@Import({TestcontainersConfiguration.class, ContractDetailSnapshotIT.SnapshotConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
class ContractDetailSnapshotIT {

	private static final UUID SYSTEM_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

	/** Period 1 is due 2026-02-28; with the 3-day grace, 2026-03-05 is two days past due. */
	private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 3, 5);

	/** Below the 3,146.66 gross penalty that two late days accrue on period 1, so the cap accepts it. */
	private static final BigDecimal WAIVER = new BigDecimal("2000.00");

	@Autowired
	MockMvc mockMvc;

	@Autowired
	ObjectMapper objectMapper;

	@Autowired
	@FixtureJdbc
	JdbcTemplate jdbc;

	@Autowired
	ContractCommandService contracts;

	@Autowired
	InstallmentBillingPort billing;

	@Autowired
	PenaltyAccrualPort penalty;

	@Autowired
	PenaltyAdjustmentRetryingService adjustments;

	@Autowired
	AuditContext auditContext;

	@Autowired
	BlockingPenaltySnapshotPort blockingSnapshot;

	private UUID actorId;
	private String token;
	private UUID contractId;
	private UUID installmentId;

	@BeforeEach
	void seedActiveContractWithAccruedPenalty() {
		truncateDomainTables();
		jdbc.update("delete from app_user where id <> ?", SYSTEM_USER_ID);
		actorId = jdbc.queryForObject("""
				insert into app_user (username, password_hash, full_name, role, is_active, created_at, updated_at)
					values (?, 'test-hash', 'Snapshot IT Actor', 'ADMIN_OPERASIONAL', TRUE,
						clock_timestamp(), clock_timestamp())
					returning id""", UUID.class, "snapshot-it-actor-" + UUID.randomUUID());
		token = TestJwts.forRoles(actorId, AppRole.ADMIN_OPERASIONAL.name());

		ContractResponse draft = contracts.create("snapshot-it-contract-" + UUID.randomUUID(),
				new CreateContractRequest(
						new CreateCustomerRequest("Budi Santoso", "3171012501900001", "08123456789", "Jakarta"),
						new CreateAssetRequest(AssetType.MOTORCYCLE, "Honda", "Beat", null, "B1234XY"),
						new BigDecimal("20000000.00"), new BigDecimal("4000000.00"), 12, InterestScheme.FLAT,
						new BigDecimal("0.0150"), LocalDate.of(2026, 1, 31)));
		contracts.activate(draft.id(), null);
		contractId = draft.id();
		billing.billDueInterest(contractId, BUSINESS_DATE);
		penalty.accrueDuePenalty(contractId, BUSINESS_DATE);
		installmentId = jdbc.queryForObject(
				"select id from installment where contract_id = ? and period_no = 1", UUID.class, contractId);

		blockingSnapshot.reset();
	}

	@AfterEach
	void cleanUp() {
		blockingSnapshot.release();
		truncateDomainTables();
	}

	@Test
	void aWaiverCommittedMidReadIsNotHalfAppliedToTheDetailAndTheNextReadSeesIt() throws Exception {
		BigDecimal arrearsBefore = arrears(getDetail());
		assertThat(arrearsBefore).isPositive();

		blockingSnapshot.armBlockOnNextCall();
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			Future<MvcResult> parkedRead = pool.submit(this::getDetail);

			// The read has run its first statements, so its snapshot exists; it is parked before the
			// adjustment sums. Commit a real waiver from this thread in the meantime.
			assertThat(blockingSnapshot.awaitBlocked()).isTrue();
			auditContext.setActor(actorId);
			try {
				adjustments.adjust(contractId, installmentId, PenaltyAdjustmentType.WAIVE, WAIVER,
						"waiver committed during a detail read", "snapshot-it-waiver");
			} finally {
				auditContext.resetToSystem();
			}
			assertThat(jdbc.queryForObject("select count(*) from penalty_adjustment where installment_id = ?",
					Long.class, installmentId)).isEqualTo(1L);

			blockingSnapshot.releaseBlocked();
			MvcResult parked = parkedRead.get(30, TimeUnit.SECONDS);

			// The parked read answers entirely from the state before the waiver.
			assertThat(arrears(parked)).isEqualByComparingTo(arrearsBefore);
		} finally {
			pool.shutdownNow();
			assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
		}

		// A read that starts after the commit sees the waiver.
		assertThat(arrears(getDetail())).isEqualByComparingTo(arrearsBefore.subtract(WAIVER));
	}

	private MvcResult getDetail() throws Exception {
		MvcResult result = mockMvc.perform(get("/api/v1/contracts/" + contractId)
				.header("Authorization", "Bearer " + token)).andReturn();
		assertThat(result.getResponse().getStatus())
				.as("detail returned %s", result.getResponse().getContentAsString())
				.isEqualTo(200);
		return result;
	}

	private BigDecimal arrears(MvcResult result) throws Exception {
		JsonNode summary = objectMapper.readTree(result.getResponse().getContentAsString())
				.get("data").get("summary");
		return new BigDecimal(summary.get("arrears_amount").asString());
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

	/**
	 * Decorates the real {@link InstallmentPenaltyPort}. When armed, the next ACTIVE-contract snapshot read runs
	 * for real and then parks, so the surrounding detail transaction holds its snapshot while another
	 * transaction commits. Every other call passes straight through.
	 */
	static final class BlockingPenaltySnapshotPort implements InstallmentPenaltyPort {

		private final InstallmentPenaltyPort delegate;
		private final AtomicBoolean armed = new AtomicBoolean(false);
		private volatile CountDownLatch entered = new CountDownLatch(1);
		private volatile CountDownLatch release = new CountDownLatch(1);

		BlockingPenaltySnapshotPort(InstallmentPenaltyPort delegate) {
			this.delegate = delegate;
		}

		@Override
		public InstallmentPenaltySnapshot loadPenaltySnapshot(UUID contractId) {
			InstallmentPenaltySnapshot snapshot = delegate.loadPenaltySnapshot(contractId);
			if (armed.compareAndSet(true, false)) {
				entered.countDown();
				await(release);
			}
			return snapshot;
		}

		@Override
		public InstallmentPenaltySnapshot loadPenaltySnapshotAnyStatus(UUID contractId) {
			return delegate.loadPenaltySnapshotAnyStatus(contractId);
		}

		@Override
		public List<InstallmentPenaltySnapshot> loadPenaltySnapshots(Collection<UUID> contractIds) {
			return delegate.loadPenaltySnapshots(contractIds);
		}

		@Override
		public void applyPenaltyAccrual(UUID contractId, Map<UUID, BigDecimal> accruedByInstallment) {
			delegate.applyPenaltyAccrual(contractId, accruedByInstallment);
		}

		void armBlockOnNextCall() {
			armed.set(true);
		}

		boolean awaitBlocked() throws InterruptedException {
			return entered.await(10, TimeUnit.SECONDS);
		}

		void releaseBlocked() {
			release.countDown();
		}

		void reset() {
			armed.set(false);
			entered = new CountDownLatch(1);
			release = new CountDownLatch(1);
		}

		void release() {
			release.countDown();
		}

		private static void await(CountDownLatch latch) {
			try {
				if (!latch.await(20, TimeUnit.SECONDS)) {
					throw new IllegalStateException("penalty snapshot test double was not released");
				}
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("penalty snapshot test double interrupted", interrupted);
			}
		}
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class SnapshotConfig {

		@Bean
		@Primary
		Clock fixedClock() {
			return new FixedClock(BUSINESS_DATE);
		}

		@Bean
		BlockingPenaltySnapshotPort blockingPenaltySnapshotPort(InstallmentPenaltyService real) {
			return new BlockingPenaltySnapshotPort(real);
		}

		@Bean
		@Primary
		InstallmentPenaltyPort primaryInstallmentPenaltyPort(BlockingPenaltySnapshotPort blocking) {
			return blocking;
		}
	}
}
