package com.serfira.contract;

import com.serfira.TestcontainersConfiguration;
import com.serfira.contract.api.ContractResponse;
import com.serfira.contract.api.CreateAssetRequest;
import com.serfira.contract.api.CreateContractRequest;
import com.serfira.contract.api.CreateCustomerRequest;
import com.serfira.contract.application.ContractCommandService;
import com.serfira.contract.domain.AssetType;
import com.serfira.contract.domain.InterestScheme;
import com.serfira.shared.audit.AuditContext;
import com.serfira.shared.clock.Clock;
import com.serfira.shared.clock.FixedClock;
import com.serfira.shared.error.BadRequestException;
import com.serfira.shared.error.ConflictException;
import com.serfira.shared.error.IdempotencyKeyExpiredException;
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
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * B5 — create retry safety at the service level (TS §2.5, ADR-007): a claim is committed atomically
 * with the business write, an identical retry replays the stored response instead of executing
 * again, and racing retries with one key produce exactly one contract.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ContractIdempotencyIT {

	private static final String NIK = "3171012501900001";
	private static final String PHONE = "08123456789";

	@Autowired
	ContractCommandService commands;

	@Autowired
	AuditContext auditContext;

	@Autowired
	Clock clock;

	@Autowired
	@FixtureJdbc
	JdbcTemplate jdbc;

	private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 1, 10);

	@BeforeEach
	void cleanDomainTables() {
		fixedClock().setDate(BUSINESS_DATE);
		truncateDomainTables();
	}

	@AfterEach
	void leaveCleanSharedDatabase() {
		truncateDomainTables();
	}

@Test
	void anIdenticalRetryReplaysTheStoredResponseWithoutExecutingAgain() {
		CreateContractRequest request = contractRequest("20000000.00", "4000000.00");

		ContractResponse first = commands.create("replay-key", request);
		ContractResponse second = commands.create("replay-key", request);

		assertThat(second.id()).isEqualTo(first.id());
		assertThat(second.contractNo()).isEqualTo(first.contractNo());
		assertThat(count("contract")).isEqualTo(1L);
		assertThat(count("asset")).isEqualTo(1L);
		assertThat(jdbc.queryForObject("""
				select count(*) from idempotency_keys
				where endpoint = 'POST /api/v1/contracts' and status = 'COMPLETED'
					and request_hash is not null and length(request_hash) = 64
				""", Long.class)).isEqualTo(1L);
		// Replay stores the masked projection only: no plaintext PII at rest for the retry path.
		assertThat(jdbc.queryForObject("select response_json from idempotency_keys", String.class))
				.contains(first.contractNo())
				.doesNotContain(NIK)
				.doesNotContain("628123456789");
	}

	@Test
	void theSameKeyWithADifferentPayloadIsAConflict() {
		commands.create("conflict-key", contractRequest("20000000.00", "4000000.00"));

		assertThatThrownBy(() -> commands.create("conflict-key", contractRequest("21000000.00", "4000000.00")))
				.isInstanceOf(ConflictException.class)
				.hasMessageContaining("already used");
		assertThat(count("contract")).isEqualTo(1L);
	}

	@Test
	void aMissingOrBlankKeyIsRejectedBeforeAnythingIsWritten() {
		assertThatThrownBy(() -> commands.create(null, contractRequest("20000000.00", "4000000.00")))
				.isInstanceOf(BadRequestException.class);
		assertThatThrownBy(() -> commands.create("   ", contractRequest("20000000.00", "4000000.00")))
				.isInstanceOf(BadRequestException.class);

		assertThat(count("contract")).isZero();
		assertThat(count("customer")).isZero();
		assertThat(count("idempotency_keys")).isZero();
	}

	@Test
	void racingRetriesWithOneKeyCreateExactlyOneContract() throws Exception {
		CountDownLatch startTogether = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(3);
		List<UUID> contractIds = Collections.synchronizedList(new ArrayList<>());
		List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
		try {
			List<Future<ContractResponse>> futures = new ArrayList<>();
			for (int attempt = 0; attempt < 3; attempt++) {
				futures.add(pool.submit(() -> {
					startTogether.await(5, TimeUnit.SECONDS);
					return commands.create("racing-key", contractRequest("20000000.00", "4000000.00"));
				}));
			}
			startTogether.countDown();
			for (Future<ContractResponse> future : futures) {
				try {
					contractIds.add(future.get(30, TimeUnit.SECONDS).id());
				} catch (ExecutionException ex) {
					failures.add(ex.getCause());
				}
			}
		} finally {
			pool.shutdownNow();
		}

		assertThat(contractIds).isNotEmpty();
		assertThat(contractIds).containsOnly(contractIds.get(0));
		assertThat(count("contract")).isEqualTo(1L);
		assertThat(count("idempotency_keys")).isEqualTo(1L);
		// The claim is INSERT ... ON CONFLICT (endpoint, key) DO NOTHING, so under READ COMMITTED a losing
		// retry blocks until the winner commits and then replays the stored response — commonly returning the
		// same id with no failure. Any loser that does throw must be a domain ConflictException
		// (ErrorCode.CONFLICT), never a raw SQLException / optimistic-lock error and never null — so no loser
		// can quietly write a second contract (ADR-017, TS §2.5).
		assertThat(failures).as("losing retries must fail loudly, never write a second contract: %s", failures)
				.allSatisfy(cause -> assertThat(cause).isInstanceOf(ConflictException.class));
	}

	@Test
	void reusingTheKeyPastRetentionIsRejectedAsExpiredAndCreatesNoSecondContract() {
		CreateContractRequest request = contractRequest("20000000.00", "4000000.00");
		commands.create("expiring-key", request);

		// Option A (ADR-017): past the 7-day window the key is spent, so the same body is rejected before
		// anything is written — no takeover, no second contract.
		fixedClock().advanceBy(Duration.ofDays(8));
		assertThatThrownBy(() -> commands.create("expiring-key", request))
				.isInstanceOf(IdempotencyKeyExpiredException.class);

		// A different body is equally spent (the key, not the payload, is the single-use unit).
		assertThatThrownBy(() -> commands.create("expiring-key", contractRequest("21000000.00", "4000000.00")))
				.isInstanceOf(IdempotencyKeyExpiredException.class);
		assertThat(count("contract")).isEqualTo(1L);
	}

	@Test
	void aReusedKeyWhoseClaimRowWasAlreadyDeletedStillReportsExpiredViaTheBackstop() {
		commands.create("cleaned-key", contractRequest("20000000.00", "4000000.00"));

		// Simulate the F4/T18 cleanup job deleting the retention row; the permanent uq_contract_idempotency
		// backstop must still keep the key spent and report the same expired-key code.
		jdbc.update("delete from idempotency_keys where endpoint = 'POST /api/v1/contracts' and key = 'cleaned-key'");

		// A genuinely different customer/asset so only the idempotency backstop (not the live-asset
		// invariant) can fire: reusing a spent key must still be IDEMPOTENCY_KEY_EXPIRED, not DUPLICATE.
		CreateContractRequest otherParty = new CreateContractRequest(
				new CreateCustomerRequest("Siti Aminah", "3171012501900002", "08123456780", "Bandung"),
				new CreateAssetRequest(AssetType.MOTORCYCLE, "Yamaha", "Mio", null, "D5678ZZ"),
				new BigDecimal("20000000.00"), new BigDecimal("4000000.00"), 12, InterestScheme.FLAT,
				new BigDecimal("0.0150"), LocalDate.of(2026, 1, 31));
		assertThatThrownBy(() -> commands.create("cleaned-key", otherParty))
				.isInstanceOf(IdempotencyKeyExpiredException.class);
		assertThat(count("contract")).isEqualTo(1L);
	}

	@Test
	void theClaimRowCarriesTheActorAndTheConfiguredRetention() {
		UUID actor = insertActor();

		AtomicReference<ContractResponse> created = new AtomicReference<>();
		auditContext.runAs(actor, () -> created.set(commands.create("audited-key", contractRequest("20000000.00", "4000000.00"))));

		assertThat(created.get()).isNotNull();
		assertThat(jdbc.queryForObject("select created_by from idempotency_keys", UUID.class)).isEqualTo(actor);
		assertThat(jdbc.queryForObject("select created_by from contract where id = ?", UUID.class, created.get().id()))
				.isEqualTo(actor);
		assertThat(jdbc.queryForObject("select expires_at::date from idempotency_keys", java.sql.Date.class))
				.isEqualTo(java.sql.Date.valueOf(clock.today().plusDays(7)));
	}

	private static CreateContractRequest contractRequest(String assetPrice, String downPayment) {
		return new CreateContractRequest(
				new CreateCustomerRequest("Budi Santoso", NIK, PHONE, "Jakarta"),
				new CreateAssetRequest(AssetType.MOTORCYCLE, "Honda", "Beat", null, "B1234XY"),
				new BigDecimal(assetPrice), new BigDecimal(downPayment), 12, InterestScheme.FLAT,
				new BigDecimal("0.0150"), LocalDate.of(2026, 1, 31));
	}

	private UUID insertActor() {
		return jdbc.queryForObject("""
				insert into app_user (username, password_hash, full_name, role, is_active, created_at, updated_at)
					values (?, 'test-hash', 'IT Actor', 'ADMIN_OPERASIONAL', TRUE, clock_timestamp(), clock_timestamp())
					returning id
				""", UUID.class, "it-actor-" + UUID.randomUUID());
	}

	private long count(String table) {
		return jdbc.queryForObject("select count(*) from " + table, Long.class);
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
	static class RetentionClockConfig {
		@Bean
		@Primary
		Clock fixedClock() {
			return new FixedClock(BUSINESS_DATE);
		}
	}
}