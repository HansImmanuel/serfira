"use client";

import { useEffect, useRef, useState } from "react";

import { PaymentStatusBadge } from "@/components/contracts/ContractStatusBadge";
import { periodLabel } from "@/components/contracts/installmentLabels";
import { EmptyPanel } from "@/components/shared/EmptyPanel";
import { MoneyDisplay } from "@/components/shared/MoneyDisplay";
import { statusRowAttributes } from "@/components/shared/StatusIndicator";
import { Button } from "@/components/ui/button";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { formatDateTime } from "@/lib/format";
import { allocationLabel, channelLabel } from "@/lib/paymentLabels";
import { cn } from "@/lib/utils";
import type { Installment } from "@/types/contract";
import type { AllocationType, ContractPayment, PaymentAllocation } from "@/types/payment";

/** Waterfall order inside one installment (ADR-009): penalty, then interest, then principal. */
const WATERFALL_RANK: Record<AllocationType, number> = { PENALTY: 0, INTEREST: 1, PRINCIPAL: 2, EXCESS: 3 };

/**
 * The API returns a payment's allocation lines in no defined order, so the display order is derived here:
 * by the installment's period, then by waterfall rank, with EXCESS (no installment) last. An installment the
 * schedule does not (yet) know sorts after the known periods, its lines kept together in the order its id first
 * appears. Only the order is derived; every amount is shown as returned.
 */
function sortAllocations(
  allocations: PaymentAllocation[],
  installments: Installment[] | undefined,
): PaymentAllocation[] {
  const firstSeen = new Map<string, number>();
  allocations.forEach((allocation, index) => {
    if (allocation.installment_id !== null && !firstSeen.has(allocation.installment_id)) {
      firstSeen.set(allocation.installment_id, index);
    }
  });
  const groupOf = (allocation: PaymentAllocation): [number, number] => {
    if (allocation.installment_id === null) {
      return [Number.POSITIVE_INFINITY, 0];
    }
    const match = installments?.find((installment) => installment.id === allocation.installment_id);
    return match === undefined
      ? [Number.MAX_SAFE_INTEGER, firstSeen.get(allocation.installment_id) ?? 0]
      : [match.period_no, 0];
  };
  const compare = (x: number, y: number): number => (x === y ? 0 : x < y ? -1 : 1);
  return [...allocations].sort((a, b) => {
    const [periodA, seenA] = groupOf(a);
    const [periodB, seenB] = groupOf(b);
    return (
      compare(periodA, periodB) ||
      compare(seenA, seenB) ||
      WATERFALL_RANK[a.allocation_type] - WATERFALL_RANK[b.allocation_type]
    );
  });
}

function PaymentRow({
  payment,
  installments,
  highlighted,
  onVoid,
}: {
  payment: ContractPayment;
  installments: Installment[] | undefined;
  highlighted: boolean;
  onVoid?: (payment: ContractPayment) => void;
}) {
  const [expanded, setExpanded] = useState(false);
  const rowRef = useRef<HTMLTableRowElement>(null);
  const voided = payment.status === "VOIDED";

  useEffect(() => {
    if (highlighted) {
      rowRef.current?.scrollIntoView?.({ block: "center" });
    }
  }, [highlighted]);

  return (
    <>
      <TableRow
        id={`payment-${payment.id}`}
        ref={rowRef}
        {...statusRowAttributes(payment.status)}
        data-highlighted={highlighted ? "true" : undefined}
        data-expanded={expanded ? "true" : undefined}
      >
        <TableCell className="num">{payment.payment_no}</TableCell>
        <TableCell className="num">{formatDateTime(payment.paid_at)}</TableCell>
        <TableCell>{channelLabel(payment.channel)}</TableCell>
        <TableCell>
          {voided ? (
            <div className="space-y-0.5 text-xs">
              <PaymentStatusBadge status={payment.status} />
              {payment.voided_at === null ? null : (
                <div className="text-muted-foreground">{`Dibatalkan ${formatDateTime(payment.voided_at)}`}</div>
              )}
              {payment.void_reason === null ? null : (
                <div className="text-muted-foreground">{payment.void_reason}</div>
              )}
            </div>
          ) : (
            <PaymentStatusBadge status={payment.status} />
          )}
        </TableCell>
        <TableCell className="text-right">
          <MoneyDisplay value={payment.amount} className={cn(voided && "text-muted-foreground line-through")} />
        </TableCell>
        <TableCell className="text-right">
          <MoneyDisplay value={payment.excess_amount} className={cn(voided && "text-muted-foreground")} />
        </TableCell>
        <TableCell className="space-x-1 text-right whitespace-nowrap">
          {onVoid !== undefined && payment.status === "POSTED" ? (
            <Button
              variant="ghost"
              size="sm"
              className="text-destructive hover:text-destructive"
              aria-label={`Batalkan ${payment.payment_no}`}
              onClick={() => onVoid(payment)}
            >
              Batalkan
            </Button>
          ) : null}
          <Button
            variant="ghost"
            size="sm"
            aria-expanded={expanded}
            aria-controls={expanded ? `payment-${payment.id}-allocations` : undefined}
            onClick={() => setExpanded((current) => !current)}
          >
            Rincian
          </Button>
        </TableCell>
      </TableRow>
      {expanded ? (
        <TableRow id={`payment-${payment.id}-allocations`} className="bg-surface-sunken hover:bg-surface-sunken">
          <TableCell colSpan={7}>
            {payment.allocations.length === 0 ? (
              <p className="text-sm text-muted-foreground">Tidak ada alokasi.</p>
            ) : (
              <ul className="space-y-1 text-sm">
                {sortAllocations(payment.allocations, installments).map((allocation, index) => (
                  <li
                    key={`${allocation.installment_id ?? "excess"}-${allocation.allocation_type}-${index}`}
                    className="flex justify-between gap-4"
                  >
                    <span>
                      {periodLabel(installments, allocation.installment_id)} · {allocationLabel(allocation.allocation_type)}
                    </span>
                    <MoneyDisplay value={allocation.amount} className={cn(voided && "text-muted-foreground")} />
                  </li>
                ))}
              </ul>
            )}
          </TableCell>
        </TableRow>
      ) : null}
    </>
  );
}

/**
 * Payment history (Pembayaran tab): the rows exactly as the API returns them (newest first). A VOIDED
 * payment keeps its row, flagged with the void time and reason; its amounts render muted. `highlightId`
 * marks and scrolls to the payment a statement link points at. With `onVoid`, each POSTED row offers
 * "Batalkan", which asks the void dialog to open for that payment (FE §2.11).
 */
export function PaymentHistoryTable({
  payments,
  installments,
  highlightId,
  onVoid,
}: {
  payments: ContractPayment[];
  installments: Installment[] | undefined;
  highlightId: string | null;
  onVoid?: (payment: ContractPayment) => void;
}) {
  return (
    <Table>
      <TableHeader>
        <TableRow>
          <TableHead>No. pembayaran</TableHead>
          <TableHead>Waktu bayar</TableHead>
          <TableHead>Channel</TableHead>
          <TableHead>Status</TableHead>
          <TableHead className="text-right">Jumlah</TableHead>
          <TableHead className="text-right">Kelebihan</TableHead>
          <TableHead className="text-right">
            <span className="sr-only">Aksi</span>
          </TableHead>
        </TableRow>
      </TableHeader>
      <TableBody>
        {payments.length === 0 ? (
          <TableRow>
            <TableCell colSpan={7} className="p-0">
              <EmptyPanel message="Belum ada pembayaran untuk kontrak ini." />
            </TableCell>
          </TableRow>
        ) : (
          payments.map((payment) => (
            <PaymentRow
              key={payment.id}
              payment={payment}
              installments={installments}
              highlighted={payment.id === highlightId}
              onVoid={onVoid}
            />
          ))
        )}
      </TableBody>
    </Table>
  );
}
