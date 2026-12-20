package com.serfira.ledger.application;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * Read-only view of what the journal had recorded before an instant. Journal entries are append-only, so the
 * answer for a given instant never changes once that instant has passed.
 *
 * <p>Every filter is on {@code posted_at}, the moment an entry was recorded, never on {@code entry_date}, the
 * accounting date: interest billed today for a due date last month is not part of last month's view.
 *
 * <p>It must run inside the caller's transaction, so that a caller assembling several sources
 * reads them all from one database snapshot.
 */
public interface LedgerHistoryPort {

	/**
	 * Interest recognized per installment before {@code before}: the net {@code PIUTANG_BUNGA} movement of the
	 * {@code BILLING} entries, keyed by the entries' {@code ref_id}, which is the installment. Installments
	 * with no such entry are absent.
	 */
	Map<UUID, BigDecimal> billedInterestByInstallment(OffsetDateTime before);
}
