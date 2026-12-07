"use client";

import { StatusLabel } from "@/components/shared/StatusIndicator";
import type { ContractStatus, InstallmentStatus } from "@/types/contract";
import type { PaymentStatus } from "@/types/payment";

/*
 * The three status badges keep their names and props; all of them render the one status mapping (ADR-028,
 * spec §4.2). The label stays the domain term so it matches the API and the ledger.
 */

/** Contract status badge. */
export function ContractStatusBadge({ status }: { status: ContractStatus }) {
  return <StatusLabel status={status} />;
}

/** Payment status badge (Pembayaran tab). */
export function PaymentStatusBadge({ status }: { status: PaymentStatus }) {
  return <StatusLabel status={status} />;
}

/** Installment status badge (FE §2.5); WRITTEN_OFF keeps its strike-through. */
export function InstallmentStatusBadge({ status }: { status: InstallmentStatus }) {
  return <StatusLabel status={status} className={status === "WRITTEN_OFF" ? "line-through" : undefined} />;
}
