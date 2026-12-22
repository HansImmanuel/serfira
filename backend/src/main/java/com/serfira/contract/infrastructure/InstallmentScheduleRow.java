package com.serfira.contract.infrastructure;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * The schedule fields of one installment that do not change once its contract is active, plus the write-off
 * pair. A write-off happens at most once per installment and stamps both columns together, so
 * {@code (writtenOffAmount, writtenOffAt)} is a complete record of that single event.
 */
public record InstallmentScheduleRow(UUID installmentId, UUID contractId, String contractNo, int gracePeriodDays,
		int periodNo, LocalDate dueDate, BigDecimal principalAmount, BigDecimal writtenOffAmount,
		OffsetDateTime writtenOffAt) {
}
