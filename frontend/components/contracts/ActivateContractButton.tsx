"use client";

import { useState } from "react";
import { toast } from "sonner";
import { Play } from "lucide-react";

import { ErrorAlert } from "@/components/shared/ErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from "@/components/ui/dialog";
import { useActivateContract, useRefreshContract } from "@/hooks/useContract";
import { ApiError } from "@/lib/api";
import { formatDate } from "@/lib/format";

/**
 * Activates a DRAFT contract (FE §2.4).
 *
 * <p>The form deliberately has no date input: the effective start date is the contract's
 * `planned_start_date` (ADR-006), so activation cannot silently move the schedule. The request
 * carries no `Idempotency-Key` because the action is idempotent by state (ADR-007). It carries the
 * displayed `version`, so a draft changed by someone else since it was loaded is refused, not activated.
 */
export function ActivateContractButton({
  contractId,
  plannedStartDate,
  version,
}: {
  contractId: string;
  plannedStartDate: string;
  version: number;
}) {
  const [open, setOpen] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const mutation = useActivateContract(contractId, version);
  const refreshContract = useRefreshContract(contractId);
  // Another operator changed the draft after this page loaded. Retrying would send the same stale
  // version and conflict again, so the dialog offers a reload instead of a retry.
  const versionConflict =
    mutation.error instanceof ApiError && mutation.error.code === "CONCURRENT_MODIFICATION";

  function handleOpenChange(next: boolean) {
    setOpen(next);
    if (!next) {
      mutation.reset();
    }
  }

  /**
   * Loads the draft's current terms and closes the dialog. It never activates: the operator reviews the
   * reloaded contract and opens the dialog again to confirm.
   */
  async function handleRefresh() {
    setRefreshing(true);
    try {
      await refreshContract();
      handleOpenChange(false);
    } finally {
      setRefreshing(false);
    }
  }

  async function handleActivate() {
    try {
      await mutation.mutateAsync();
      setOpen(false);
      toast.success("Kontrak diaktifkan dan jadwal angsuran dibuat.");
    } catch {
      // The mutation error renders inside the dialog; keep it open so the operator can retry.
    }
  }

  return (
    <Dialog open={open} onOpenChange={handleOpenChange}>
      <DialogTrigger asChild>
        <Button size="sm">
          <Play className="size-4" aria-hidden="true" />
          Aktifkan
        </Button>
      </DialogTrigger>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>Aktifkan kontrak?</DialogTitle>
          <DialogDescription>
            Jadwal angsuran dibuat dengan tanggal efektif {formatDate(plannedStartDate)}. Setelah aktif,
            kontrak tidak dapat dikembalikan ke DRAFT.
          </DialogDescription>
        </DialogHeader>
        {versionConflict ? (
          <Alert variant="destructive">
            <AlertTitle>Data kontrak sudah berubah</AlertTitle>
            <AlertDescription>
              <span>
                Kontrak ini diubah setelah halaman dimuat. Muat ulang datanya, periksa kembali, lalu aktifkan
                lagi.
              </span>
              <Button variant="outline" size="sm" className="mt-2" onClick={handleRefresh} disabled={refreshing}>
                {refreshing ? "Memuat ulang…" : "Muat ulang data"}
              </Button>
            </AlertDescription>
          </Alert>
        ) : mutation.isError ? (
          <ErrorAlert error={mutation.error} title="Aktivasi gagal" />
        ) : null}
        <DialogFooter>
          <Button variant="outline" onClick={() => handleOpenChange(false)} disabled={mutation.isPending}>
            Batal
          </Button>
          <Button onClick={handleActivate} disabled={mutation.isPending || versionConflict || refreshing}>
            {mutation.isPending ? "Mengaktifkan…" : "Aktifkan kontrak"}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
