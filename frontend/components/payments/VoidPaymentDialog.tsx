"use client";

import { type Ref, useEffect, useImperativeHandle, useRef, useState } from "react";
import { toast } from "sonner";

import { ErrorAlert } from "@/components/shared/ErrorAlert";
import { MoneyDisplay } from "@/components/shared/MoneyDisplay";
import type { OperationDialogHandle } from "@/components/shared/operationHandle";
import { useReturnFocus } from "@/components/shared/returnFocus";
import { SpentKeyAlert } from "@/components/shared/SpentKeyAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { useIdempotencyKey } from "@/hooks/useIdempotencyKey";
import { useVoidPayment } from "@/hooks/usePayment";
import { ApiError } from "@/lib/api";
import { formatDateTime } from "@/lib/format";
import { isOutcomeUnknown, isSpentKeyError } from "@/lib/idempotency";
import { REASON_MAX_LENGTH, validateReason } from "@/lib/reason";
import type { ContractPayment } from "@/types/payment";

const CREDIT_CONSUMED_MESSAGE =
  "Kredit dari kelebihan bayar ini sudah dipakai, sehingga pembayaran tidak dapat dibatalkan.";

/** Definite refusals about the payment itself (FE §2.11): sending the same void again cannot succeed. */
const FINAL_CODES: ReadonlySet<string> = new Set([
  "PAYMENT_NOT_VOIDABLE",
  "PAYMENT_CREDIT_CONSUMED",
  "PAYMENT_NOT_FOUND",
]);

/** The server's message, except `PAYMENT_CREDIT_CONSUMED`, whose copy the spec fixes in Indonesian. */
function displayedError(error: Error): Error {
  return error instanceof ApiError && error.code === "PAYMENT_CREDIT_CONSUMED"
    ? new ApiError(error.code, CREDIT_CONSUMED_MESSAGE, error.status)
    : error;
}

/**
 * One logical void on one payment: its payment, `Idempotency-Key`, reason, the attempt's outcome and the open state all live
 * here, and closing the dialog resets none of it (FE §1.4, ADR-017). Only `VoidPaymentDialog` remounts this
 * component — after a success, or on "Mulai form baru" — and a remount is the only thing that mints a key.
 *
 * <p>A row's `open(payment)` switches to that payment only while the operation is settled. A definite answer
 * rolled the server's claim back, so the same key is safe for another payment; an unknown outcome, a spent key
 * or a request in flight instead reopens this operation on its own payment (`OperationDialogHandle`).
 */
function VoidPaymentOperation({
  contractId,
  canStartNew,
  initialTarget,
  initiallyOpen,
  onCompleted,
  onRestart,
  onCloseAutoFocus,
  onUnresolvedChange,
  ref,
}: {
  contractId: string;
  canStartNew: boolean;
  initialTarget: ContractPayment;
  initiallyOpen: boolean;
  onCompleted: () => void;
  onRestart: (target: ContractPayment) => void;
  onCloseAutoFocus: (event: Event) => void;
  onUnresolvedChange?: (unresolved: boolean) => void;
  ref: Ref<OperationDialogHandle<ContractPayment>>;
}) {
  const idempotencyKey = useIdempotencyKey();
  const [target, setTarget] = useState(initialTarget);
  const [open, setOpen] = useState(initiallyOpen);
  const [reasonInput, setReasonInput] = useState("");
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [sentWhileUnknown, setSentWhileUnknown] = useState(false);
  const mutation = useVoidPayment(contractId);
  const spentKeyError = mutation.isError && isSpentKeyError(mutation.error) ? mutation.error : null;
  // No definite answer came back (network error, 5xx, SESSION_CHANGED): the void may have committed.
  const outcomeUnknown = mutation.isError && isOutcomeUnknown(mutation.error, sentWhileUnknown);
  const unresolved = outcomeUnknown || spentKeyError !== null || mutation.isPending;
  const finalAnswer =
    mutation.isError && mutation.error instanceof ApiError && FINAL_CODES.has(mutation.error.code);
  // A new void needs a voidable contract; re-sending one whose outcome is unknown does not, since it carries its
  // original key and body and the server replays the stored result (or answers truthfully).
  const canSubmit = (canStartNew || outcomeUnknown) && spentKeyError === null && !finalAnswer;
  const startBlocked = !canStartNew && !outcomeUnknown && spentKeyError === null && !mutation.isPending;

  useImperativeHandle(ref, () => ({
    open(next: ContractPayment) {
      if (!unresolved) {
        if (target.id !== next.id) {
          setTarget(next);
          setReasonInput("");
          setFieldError(null);
        }
        // A definite refusal was read before the dialog closed; reopening from a row starts a fresh attempt.
        mutation.reset();
        setSentWhileUnknown(false);
      }
      setOpen(true);
    },
    resume() {
      setOpen(true);
    },
  }));

  // Contract Detail offers "Lanjutkan" while an answer is still owed, since the row that opened this operation
  // may be gone after the refetch. A remount (success, "Mulai form baru") reports the new operation's state.
  const owesAnswer = outcomeUnknown || spentKeyError !== null;
  useEffect(() => {
    onUnresolvedChange?.(owesAnswer);
    return () => onUnresolvedChange?.(false);
  }, [owesAnswer, onUnresolvedChange]);

  function changeOpen(next: boolean) {
    if (!next && mutation.isPending) {
      // Closing now would hide the outcome of a void that is still in flight.
      return;
    }
    setOpen(next);
  }

  async function handleVoid() {
    if (!canSubmit) {
      return;
    }
    const result = validateReason(reasonInput);
    if ("error" in result) {
      setFieldError(result.error);
      return;
    }
    setFieldError(null);
    setSentWhileUnknown(outcomeUnknown);
    try {
      const voided = await mutation.mutateAsync({
        paymentId: target.id,
        payload: { reason: result.reason },
        idempotencyKey,
      });
      setOpen(false);
      toast.success(`Pembayaran ${voided.payment_no} dibatalkan.`);
      onCompleted();
    } catch {
      // The mutation error renders inside the dialog and stays until the next attempt; the key is kept.
    }
  }

  return (
    <Dialog open={open} onOpenChange={changeOpen}>
      <DialogContent onCloseAutoFocus={onCloseAutoFocus}>
        <DialogHeader>
          <DialogTitle>Batalkan pembayaran {target.payment_no}</DialogTitle>
          <DialogDescription>
            Pembayaran dibatalkan dan alokasinya dibalik. Tindakan ini tidak dapat dibatalkan.
          </DialogDescription>
        </DialogHeader>
        <dl className="grid grid-cols-2 gap-2 text-sm">
          <dt className="text-muted-foreground">Waktu bayar</dt>
          <dd>{formatDateTime(target.paid_at)}</dd>
          <dt className="text-muted-foreground">Jumlah</dt>
          <dd>
            <MoneyDisplay value={target.amount} />
          </dd>
        </dl>
        {startBlocked ? (
          <Alert>
            <AlertTitle>Pembatalan tidak dapat dimulai</AlertTitle>
            <AlertDescription>
              Status kontrak ini tidak lagi mengizinkan pembatalan pembayaran baru.
            </AlertDescription>
          </Alert>
        ) : null}
        {spentKeyError !== null ? (
          <SpentKeyAlert title="Pembatalan tidak dicatat" error={spentKeyError} onRestart={() => onRestart(target)}>
            Permintaan ini tidak dapat diulang dengan isian ini: kunci formulirnya sudah dipakai atau tidak berlaku
            lagi, dan pembatalan sebelumnya mungkin sudah tercatat. Periksa riwayat pembayaran lebih dulu, lalu mulai
            form baru.
          </SpentKeyAlert>
        ) : mutation.isError ? (
          <div className="space-y-2">
            <ErrorAlert error={displayedError(mutation.error)} title="Pembayaran tidak dapat dibatalkan" />
            {outcomeUnknown ? (
              <p className="text-xs text-muted-foreground">
                Hasilnya belum pasti. Coba lagi mengirim permintaan yang sama: pembayaran tidak akan dibatalkan dua
                kali.
              </p>
            ) : null}
          </div>
        ) : null}
        <div className="space-y-1.5">
          <Label htmlFor="void-reason">Alasan pembatalan</Label>
          <Textarea
            id="void-reason"
            value={reasonInput}
            onChange={(event) => setReasonInput(event.target.value)}
            disabled={mutation.isPending || outcomeUnknown}
            aria-invalid={fieldError !== null}
          />
          <div className="flex justify-between gap-2">
            {fieldError === null ? (
              <span />
            ) : (
              <p className="text-xs text-destructive" role="alert">
                {fieldError}
              </p>
            )}
            <span className="text-xs text-muted-foreground">
              {reasonInput.trim().length}/{REASON_MAX_LENGTH}
            </span>
          </div>
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={() => changeOpen(false)} disabled={mutation.isPending}>
            Tutup
          </Button>
          {outcomeUnknown ? (
            <Button variant="destructive" onClick={handleVoid} disabled={mutation.isPending}>
              {mutation.isPending ? "Memproses…" : "Coba lagi"}
            </Button>
          ) : (
            <Button variant="destructive" onClick={handleVoid} disabled={mutation.isPending || !canSubmit}>
              {mutation.isPending ? "Memproses…" : "Batalkan pembayaran"}
            </Button>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/**
 * Void a posted payment (F4, FE §2.11, ADR-020). Mounted in Contract Detail outside the Tabs, which unmount
 * inactive content, so an operation whose outcome is unknown survives a tab switch; rows open it through
 * `ref.open(payment)`. `canStartNew` gates only a new void (ACTIVE, or CLOSED by MATURITY); a retry of an
 * unknown outcome stays reachable whatever the status does. No operation, and so no key, exists until a row
 * first opens one, or again after a success.
 */
export function VoidPaymentDialog({
  contractId,
  canStartNew,
  returnFocusFallback,
  onUnresolvedChange,
  ref,
}: {
  contractId: string;
  canStartNew: boolean;
  returnFocusFallback?: () => HTMLElement | null;
  onUnresolvedChange?: (unresolved: boolean) => void;
  ref?: Ref<OperationDialogHandle<ContractPayment>>;
}) {
  const returnFocus = useReturnFocus(returnFocusFallback);
  const [operation, setOperation] = useState<{
    id: number;
    target: ContractPayment | null;
    initiallyOpen: boolean;
  }>({ id: 0, target: null, initiallyOpen: false });
  const current = useRef<OperationDialogHandle<ContractPayment>>(null);

  useImperativeHandle(ref, () => ({
    open(next: ContractPayment) {
      returnFocus.capture();
      if (operation.target === null) {
        setOperation((previous) => ({ id: previous.id + 1, target: next, initiallyOpen: true }));
      } else {
        current.current?.open(next);
      }
    },
    resume() {
      returnFocus.capture();
      current.current?.resume();
    },
  }));

  if (operation.target === null) {
    return null;
  }

  return (
    <VoidPaymentOperation
      key={operation.id}
      ref={current}
      contractId={contractId}
      canStartNew={canStartNew}
      initialTarget={operation.target}
      initiallyOpen={operation.initiallyOpen}
      onCloseAutoFocus={returnFocus.restore}
      onUnresolvedChange={onUnresolvedChange}
      onCompleted={() => setOperation((current) => ({ id: current.id + 1, target: null, initiallyOpen: false }))}
      onRestart={(target) => setOperation((current) => ({ id: current.id + 1, target, initiallyOpen: true }))}
    />
  );
}
