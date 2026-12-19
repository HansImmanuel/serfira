"use client";

import { useState, type ReactNode } from "react";

import { ErrorAlert } from "@/components/shared/ErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { useReloadContract } from "@/hooks/useContract";

/**
 * Shown inside a contract dialog after the API answered 409 CONCURRENT_MODIFICATION: the contract changed after
 * the page loaded, so resending would carry the same stale version and conflict again. It offers a reload
 * instead of a retry.
 *
 * `onReloaded` runs only once the contract has been fetched again, so the page now holds the current version;
 * the dialog then closes without acting, and the operator reviews the reloaded contract before confirming. If
 * the reload fails, the page still holds the stale version: `onReloaded` is not called, the conflict stays
 * (the caller keeps its action disabled while it does), and the failure is shown next to a reload the operator
 * can try again. Rendered inside the dialog's content, so closing the dialog unmounts it and clears that failure.
 */
export function ContractVersionConflict({
  contractId,
  onReloaded,
  children,
}: {
  contractId: string;
  onReloaded: () => void;
  /** What changed and what to do after the reload, in the words of the dialog's action. */
  children: ReactNode;
}) {
  const reloadContract = useReloadContract(contractId);
  const [reloading, setReloading] = useState(false);
  const [reloadError, setReloadError] = useState<unknown>(null);

  async function handleReload() {
    setReloading(true);
    setReloadError(null);
    try {
      await reloadContract();
    } catch (error) {
      setReloadError(error);
      return;
    } finally {
      setReloading(false);
    }
    onReloaded();
  }

  return (
    <div className="space-y-2">
      <Alert variant="destructive">
        <AlertTitle>Data kontrak sudah berubah</AlertTitle>
        <AlertDescription>
          <span>{children}</span>
          <Button variant="outline" size="sm" className="mt-2" onClick={handleReload} disabled={reloading}>
            {reloading ? "Memuat ulang…" : "Muat ulang data"}
          </Button>
        </AlertDescription>
      </Alert>
      {reloadError === null ? null : <ErrorAlert error={reloadError} title="Data kontrak gagal dimuat ulang" />}
    </div>
  );
}
