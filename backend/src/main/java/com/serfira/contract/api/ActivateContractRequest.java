package com.serfira.contract.api;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

/**
 * Activation request (PRD C-2, DM §1.3). With a null {@code startDate} the effective start date defaults
 * to the contract's {@code planned_start_date}, which is what the frontend's confirmation dialog sends
 * (FE §2.4 has no date input). An explicit value overrides it and records the real disbursement date.
 *
 * @param startDate effective activation date; {@code null} means "use the planned start date"
 * @param version   the contract version the client read; a DRAFT that changed since is rejected with 409
 *                  {@code CONCURRENT_MODIFICATION} rather than activated on terms the operator never saw
 */
public record ActivateContractRequest(LocalDate startDate, @NotNull @Min(0) Long version) {
}
