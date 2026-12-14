package com.serfira.shared.idempotency;

import com.serfira.shared.job.application.PagedCleanupRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Non-transactional orchestration of the idempotency-key cleanup hygiene job (F4/T18, TS §2.5).
 *
 * <p>Physically deletes {@code idempotency_keys} rows whose retention window has passed
 * ({@code expires_at < clock.now()}, Asia/Jakarta) in bounded keyset pages, summing the per-page delete
 * counts into {@code records_processed} for one {@code job_run} row named {@code idempotency-cleanup}
 * (ADR-013 A-9: one row per invocation). Deleting a spent row never re-opens the key — the permanent
 * business-row backstops ({@code uq_contract_idempotency}, the V18 all-status
 * {@code uq_payment_idempotency}) hold independently of the claim row, so a later reuse is still rejected.
 * The 2026-10-11 ADR-017 resolution explicitly declines a pre-business-logic permanent-key probe; a voided
 * payment's key stays spent via ADR-020 D3's backstop, not this job.
 *
 * <p>Runs through {@link PagedCleanupRunner}, which records one {@code job_run} row per run, named
 * {@code idempotency-cleanup}, deletes in pages until a short page, retries a transient failure on a page with
 * backoff, and marks the run failed when an error escapes.
 */
@Service
public class IdempotencyCleanupJob {

	static final String JOB_NAME = "idempotency-cleanup";

	private final IdempotencyKeyBatchDeleter batchDeleter;
	private final PagedCleanupRunner runner;
	private final int batchSize;

	public IdempotencyCleanupJob(IdempotencyKeyBatchDeleter batchDeleter, PagedCleanupRunner runner,
			@Value("${serfira.jobs.idempotency-cleanup.batch-size:1000}") int batchSize) {
		if (batchSize < 1) {
			throw new IllegalArgumentException("batch-size must be positive");
		}
		this.batchDeleter = batchDeleter;
		this.runner = runner;
		this.batchSize = batchSize;
	}

	/** Runs the cleanup under the SYSTEM actor; invoked by the locked entry point, tests, or maintenance. */
	void run() {
		// The deleter compares expires_at with the clock itself on every page.
		runner.run(JOB_NAME, batchSize, () -> batchDeleter::deletePage);
	}
}
