package com.serfira.support;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Test-only lifecycle rows for fixtures that force a contract's status with raw SQL. A status change commits
 * only when the contract's last lifecycle event describes the new status (checked by a deferred trigger), so a
 * fixture writes the matching event first, then updates the contract as before.
 *
 * <p>Events are stamped with the database clock unless the test passes its own instant, and carry the
 * {@code UNRECORDED} cause the migration uses for closes whose cause is not known. A contract that a fixture inserted directly as non-DRAFT gets its activation
 * event here as well.
 */
public final class ContractLifecycleFixture {

	private ContractLifecycleFixture() {
	}

	/** Records the event of a close by {@code closedReason} ({@code MATURITY} or {@code SETTLEMENT}). */
	public static void recordClose(JdbcTemplate jdbc, UUID contractId, String closedReason) {
		ensureActivated(jdbc, contractId);
		append(jdbc, contractId, "CLOSED", closedReason, "UNRECORDED", null);
	}

	/** As {@link #recordClose(JdbcTemplate, UUID, String)}, recorded at the instant of the test's own clock. */
	public static void recordClose(JdbcTemplate jdbc, UUID contractId, String closedReason, OffsetDateTime at) {
		ensureActivated(jdbc, contractId);
		append(jdbc, contractId, "CLOSED", closedReason, "UNRECORDED", at);
	}

	/** Records the event of a termination by write-off. */
	public static void recordTermination(JdbcTemplate jdbc, UUID contractId) {
		ensureActivated(jdbc, contractId);
		append(jdbc, contractId, "TERMINATED", null, "WRITE_OFF", null);
	}

	private static void ensureActivated(JdbcTemplate jdbc, UUID contractId) {
		jdbc.update("""
				insert into contract_lifecycle_event
					(contract_id, sequence_no, event_type, cause_type, recorded_at, created_at)
				select ?, 1, 'ACTIVATED', 'ACTIVATION', clock_timestamp(), clock_timestamp()
				where not exists (select 1 from contract_lifecycle_event where contract_id = ?)
				""", contractId, contractId);
	}

	private static void append(JdbcTemplate jdbc, UUID contractId, String eventType, String closedReason,
			String causeType, OffsetDateTime at) {
		jdbc.update("""
				insert into contract_lifecycle_event
					(contract_id, sequence_no, event_type, closed_reason, cause_type, recorded_at, created_at)
				select ?, max(sequence_no) + 1, ?, ?, ?, coalesce(?::timestamptz, clock_timestamp()), clock_timestamp()
				from contract_lifecycle_event where contract_id = ?
				""", contractId, eventType, closedReason, causeType, at, contractId);
	}
}
