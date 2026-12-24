package com.serfira.support;

import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Test-only history rows for fixtures that set an installment's amounts with raw SQL. Reports are rebuilt from
 * the recorded history, so an amount that exists only on the installment row is invisible to them: the fixture
 * records the matching event as well, at the instant the test's clock shows.
 */
public final class ReceivableHistoryFixture {

	private ReceivableHistoryFixture() {
	}

	/** Records a posted payment that resolves {@code amount} of the installment's principal. */
	public static void recordPrincipalPayment(JdbcTemplate jdbc, UUID installmentId, BigDecimal amount,
			OffsetDateTime at) {
		recordPayment(jdbc, installmentId, "PRINCIPAL", amount, at);
	}

	/** Records a posted payment that resolves {@code amount} of the installment's recognized interest. */
	public static void recordInterestPayment(JdbcTemplate jdbc, UUID installmentId, BigDecimal amount,
			OffsetDateTime at) {
		recordPayment(jdbc, installmentId, "INTEREST", amount, at);
	}

	private static void recordPayment(JdbcTemplate jdbc, UUID installmentId, String allocationType,
			BigDecimal amount, OffsetDateTime at) {
		String key = "fixture-" + UUID.randomUUID();
		// One statement, because the payment and its allocations must agree when the transaction commits.
		jdbc.update("""
				with paid as (
					insert into payment (payment_no, contract_id, amount, channel, paid_at, idempotency_key,
						created_at, updated_at)
					select ?, contract_id, ?, 'CASH', ?, ?, ?, ? from installment where id = ?
					returning id)
				insert into payment_allocation (payment_id, installment_id, allocation_type, amount, created_at,
					updated_at)
				select id, ?, ?, ?, ?, ? from paid
				""", key.substring(0, 30), amount, at, key, at, at, installmentId, installmentId,
				allocationType, amount, at, at);
	}

	/** Records the journal entry that bills {@code amount} of interest on the installment. */
	public static void recordBilledInterest(JdbcTemplate jdbc, UUID installmentId, BigDecimal amount,
			OffsetDateTime at) {
		// One statement, because an entry must be balanced when the transaction commits.
		jdbc.update("""
				with entry as (
					insert into journal_entry (entry_date, ref_type, ref_id, posted_at, created_at)
					values (?, 'BILLING', ?, ?, ?)
					returning id)
				insert into journal_line (journal_entry_id, entry_date, account_code, debit, credit, contract_id,
					created_at)
				select entry.id, ?, side.account, side.debit, side.credit, installment.contract_id, ?
				from entry, installment,
					(values ('PIUTANG_BUNGA', ?::numeric, 0::numeric),
						('PENDAPATAN_BUNGA', 0::numeric, ?::numeric)) as side (account, debit, credit)
				where installment.id = ?
				""", at, installmentId, at, at, at, at, amount, amount, installmentId);
	}

	/** Records {@code amount} of penalty accrued on the installment. */
	public static void recordPenaltyAccrual(JdbcTemplate jdbc, UUID installmentId, BigDecimal amount,
			LocalDate accrualDate, OffsetDateTime at) {
		jdbc.update("""
				insert into penalty_accrual (installment_id, accrual_date, days_late, amount, created_at, updated_at)
				values (?, ?, 1, ?, ?, ?)
				""", installmentId, accrualDate, amount, at, at);
	}
}
