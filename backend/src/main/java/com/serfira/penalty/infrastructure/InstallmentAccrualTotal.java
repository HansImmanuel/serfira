package com.serfira.penalty.infrastructure;

import java.math.BigDecimal;
import java.util.UUID;

/** Σ accrued penalty of one installment. */
public record InstallmentAccrualTotal(UUID installmentId, BigDecimal accrued) {
}
