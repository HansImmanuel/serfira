package com.serfira.ledger.application;

import com.serfira.ledger.domain.LedgerAccount;
import com.serfira.ledger.domain.LedgerRefType;
import com.serfira.ledger.infrastructure.JournalLineRepository;
import com.serfira.ledger.infrastructure.RefAmountTotal;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * {@link LedgerHistoryPort} over the journal tables. {@code MANDATORY} propagation makes a call outside a
 * transaction fail instead of silently reading from a snapshot of its own.
 */
@Service
public class LedgerHistoryService implements LedgerHistoryPort {

	private static final int MONEY_SCALE = 2;

	private final JournalLineRepository lines;

	public LedgerHistoryService(JournalLineRepository lines) {
		this.lines = lines;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY, readOnly = true)
	public Map<UUID, BigDecimal> billedInterestByInstallment(OffsetDateTime before) {
		Objects.requireNonNull(before, "before");
		Map<UUID, BigDecimal> totals = new HashMap<>();
		for (RefAmountTotal total : lines.netMovementByRefBefore(LedgerRefType.BILLING, LedgerAccount.PIUTANG_BUNGA,
				before)) {
			totals.put(total.refId(), total.amount().setScale(MONEY_SCALE, RoundingMode.UNNECESSARY));
		}
		return totals;
	}

}
