package com.serfira.contract.application;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * Cash that resolved each installment as recorded before an instant, owned here and implemented by the payment
 * module, which owns payments and their allocations.
 *
 * <p>An allocation counts when its payment was recorded before the instant ({@code paid_at}) and had not been
 * voided before it ({@code voided_at}). Allocations are append-only and a void only stamps {@code voided_at}
 * once, so the answer for a past instant never changes. {@code EXCESS} allocations resolve no installment and
 * never count.
 *
 * <p>Must run inside the caller's transaction, so that it reads the same database snapshot as the caller's
 * other sources.
 */
public interface CashResolutionHistoryPort {

	/** Σ non-EXCESS allocation per installment, scale 2; installments with no counted allocation are absent. */
	Map<UUID, BigDecimal> cashResolvedByInstallment(OffsetDateTime before);
}
