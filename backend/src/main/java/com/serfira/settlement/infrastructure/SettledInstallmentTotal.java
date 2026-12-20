package com.serfira.settlement.infrastructure;

import java.math.BigDecimal;
import java.util.UUID;

/** Σ settled amount of one installment. */
public record SettledInstallmentTotal(UUID installmentId, BigDecimal amount) {
}
