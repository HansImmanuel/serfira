package com.serfira.contract.infrastructure;

import java.math.BigDecimal;
import java.util.UUID;

/** A summed amount for one installment. */
public record InstallmentAmountTotal(UUID installmentId, BigDecimal amount) {
}
