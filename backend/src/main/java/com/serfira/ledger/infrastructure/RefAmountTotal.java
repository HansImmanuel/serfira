package com.serfira.ledger.infrastructure;

import java.math.BigDecimal;
import java.util.UUID;

/** A summed journal amount for one {@code ref_id}. */
public record RefAmountTotal(UUID refId, BigDecimal amount) {
}
