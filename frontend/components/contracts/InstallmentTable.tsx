"use client";

import { InstallmentStatusBadge } from "@/components/contracts/ContractStatusBadge";
import { DateDisplay } from "@/components/shared/DateDisplay";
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
import { addMoney, compareMoney } from "@/lib/decimal";
import type { Installment } from "@/types/contract";

/**
 * The reusable schedule table (FE §2.5).
 *
 * <p>`recognized_total` and `resolved_amount` are not separate wire fields, so they are derived
 * exactly as the server's `InstallmentBalance` defines them (DM §1.4):
 * `principal + recognized interest + effective penalty` and
 * `paid + settled + written off`. "Bunga" shows the recognised interest because only billed
 * interest is receivable — future scheduled interest is deliberately not part of the total
 * (ADR-011). Money is summed with `BigInt` string arithmetic, never with floats.
 *
 * <p>With `onAdjustPenalty`, each row with penalty left offers "Denda", which asks the waive/reduce dialog to
 * open for that installment (FE §2.12).
 */
export function InstallmentTable({
  installments,
  onAdjustPenalty,
}: {
  installments: Installment[];
  onAdjustPenalty?: (installment: Installment) => void;
}) {
  if (installments.length === 0) {
    return <EmptyPanel message="Belum ada jadwal angsuran. Jadwal dibuat saat kontrak diaktivasi." />;
  }

  return (
    <Table>
      <TableHeader>
        <TableRow>
          <TableHead className="w-12 text-right">No.</TableHead>
          <TableHead>Jatuh Tempo</TableHead>
          <TableHead className="text-right">Pokok</TableHead>
          <TableHead className="text-right">Bunga</TableHead>
          <TableHead className="text-right">Denda</TableHead>
          <TableHead className="text-right">Total Tagihan</TableHead>
          <TableHead className="text-right">Terbayar</TableHead>
          <TableHead className="text-right">Sisa</TableHead>
          <TableHead>Status</TableHead>
          {onAdjustPenalty === undefined ? null : (
            <TableHead className="text-right">
              <span className="sr-only">Aksi</span>
            </TableHead>
          )}
        </TableRow>
      </TableHeader>
      <TableBody>
        {installments.map((installment) => {
          const recognizedTotal = addMoney(
            addMoney(installment.principal_amount, installment.recognized_interest_amount),
            installment.penalty_amount,
          );
          const resolved = addMoney(
            addMoney(installment.paid_amount, installment.settled_amount),
            installment.written_off_amount,
          );
          return (
            <TableRow key={installment.id} {...statusRowAttributes(installment.status)}>
              <TableCell className="num text-right">{installment.period_no}</TableCell>
              <TableCell>
                <DateDisplay value={installment.due_date} />
              </TableCell>
              <TableCell className="text-right">
                <MoneyDisplay value={installment.principal_amount} />
              </TableCell>
              <TableCell className="text-right">
                <MoneyDisplay value={installment.recognized_interest_amount} />
              </TableCell>
              <TableCell className="text-right">
                <MoneyDisplay value={installment.penalty_amount} />
              </TableCell>
              <TableCell className="text-right font-bold">
                <MoneyDisplay value={recognizedTotal} />
              </TableCell>
              <TableCell className="text-right">
                <MoneyDisplay value={resolved} />
              </TableCell>
              <TableCell className="text-right">
                <MoneyDisplay value={installment.outstanding} />
              </TableCell>
              <TableCell>
                <InstallmentStatusBadge status={installment.status} />
              </TableCell>
              {onAdjustPenalty === undefined ? null : (
                <TableCell className="text-right">
                  {compareMoney(installment.penalty_amount, "0.00") > 0 ? (
                    <Button
                      variant="ghost"
                      size="sm"
                      aria-label={`Denda angsuran ke-${installment.period_no}`}
                      onClick={() => onAdjustPenalty(installment)}
                    >
                      Denda
                    </Button>
                  ) : null}
                </TableCell>
              )}
            </TableRow>
          );
        })}
      </TableBody>
    </Table>
  );
}
