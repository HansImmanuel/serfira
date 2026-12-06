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
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { useIdempotencyKey } from "@/hooks/useIdempotencyKey";
import { useAdjustPenalty } from "@/hooks/usePenalty";
import { ApiError } from "@/lib/api";
import { compareMoney, normalizeMoney } from "@/lib/decimal";
import { formatMoney } from "@/lib/format";
import { isOutcomeUnknown, isSpentKeyError } from "@/lib/idempotency";
import { REASON_MAX_LENGTH, validateReason } from "@/lib/reason";
import type { Installment, Money } from "@/types/contract";
import type { PenaltyAdjustmentPayload, PenaltyAdjustmentType } from "@/types/penalty";

const EXCEEDS_MESSAGE = "Jumlah melebihi sisa denda angsuran ini.";
const AMOUNT_FORMAT_MESSAGE = "Jumlah harus lebih dari 0, maksimal 17 digit bulat dan 2 desimal.";

/** Definite refusals about the contract or installment (FE §2.12): sending the same request again cannot succeed. */
const FINAL_CODES: ReadonlySet<string> = new Set(["CONTRACT_STATE_INVALID", "NOT_FOUND", "CONTRACT_NOT_FOUND"]);

/**
 * The amount to send (FE §2.12). WAIVE is the whole remaining penalty; REDUCE is the operator's amount as
 * positive scale-2 money no larger than the remaining penalty. `remaining` is the schedule's `penalty_amount`,
 * which is already the effective penalty left (gross − adjustments − paid penalty).
 */
export function validatePenaltyAmount(
  type: PenaltyAdjustmentType,
  input: string,
  remaining: Money,
): { amount: Money } | { error: string } {
  const amount = normalizeMoney(type === "WAIVE" ? remaining : input);
  if (amount === null || compareMoney(amount, "0.00") <= 0) {
    return { error: AMOUNT_FORMAT_MESSAGE };
  }
  if (compareMoney(amount, remaining) > 0) {
    // Exact, not `formatMoney`: that rounds to whole rupiah, and the operator types cents.
    return { error: `Melebihi sisa denda (maksimal ${remaining}).` };
  }
  return { amount };
}

/** The server's message, except `PENALTY_EXCEEDS_EFFECTIVE`, whose copy the spec fixes in Indonesian. */
function displayedError(error: Error): Error {
  return error instanceof ApiError && error.code === "PENALTY_EXCEEDS_EFFECTIVE"
    ? new ApiError(error.code, EXCEEDS_MESSAGE, error.status)
    : error;
}

/**
 * One logical waive/reduce on one installment: its installment, `Idempotency-Key`, choice, amount, reason, the
 * attempt's outcome and the open state all live here, and closing the dialog resets none of it (FE §1.4,
 * ADR-017). Only `PenaltyAdjustmentDialog` remounts this component — after a success, or on "Mulai form baru" —
 * and a remount is the only thing that mints a key.
 *
 * <p>The body actually sent is kept: a retry after an unknown outcome resends exactly it, even when the
 * refetched schedule has since changed the remaining penalty a WAIVE would otherwise derive.
 */
function PenaltyAdjustmentOperation({
  contractId,
  canStartNew,
  initialTarget,
  installments,
  initiallyOpen,
  onCompleted,
  onRestart,
  onCloseAutoFocus,
  onUnresolvedChange,
  ref,
}: {
  contractId: string;
  canStartNew: boolean;
  initialTarget: Installment;
  installments: Installment[] | undefined;
  initiallyOpen: boolean;
  onCompleted: () => void;
  onRestart: (target: Installment) => void;
  onCloseAutoFocus: (event: Event) => void;
  onUnresolvedChange?: (unresolved: boolean) => void;
  ref: Ref<OperationDialogHandle<Installment>>;
}) {
  const idempotencyKey = useIdempotencyKey();
  const [target, setTarget] = useState(initialTarget);
  const [open, setOpen] = useState(initiallyOpen);
  const [type, setType] = useState<PenaltyAdjustmentType>("WAIVE");
  const [amountInput, setAmountInput] = useState("");
  const [reasonInput, setReasonInput] = useState("");
  const [amountError, setAmountError] = useState<string | null>(null);
  const [reasonError, setReasonError] = useState<string | null>(null);
  const [sentWhileUnknown, setSentWhileUnknown] = useState(false);
  const [lastPayload, setLastPayload] = useState<PenaltyAdjustmentPayload | null>(null);
  const mutation = useAdjustPenalty(contractId);
  const spentKeyError = mutation.isError && isSpentKeyError(mutation.error) ? mutation.error : null;
  // No definite answer came back (network error, 5xx, SESSION_CHANGED): the adjustment may have committed.
  const outcomeUnknown = mutation.isError && isOutcomeUnknown(mutation.error, sentWhileUnknown);
  const unresolved = outcomeUnknown || spentKeyError !== null || mutation.isPending;
  const finalAnswer =
    mutation.isError && mutation.error instanceof ApiError && FINAL_CODES.has(mutation.error.code);
  const canSubmit = (canStartNew || outcomeUnknown) && spentKeyError === null && !finalAnswer;
  const startBlocked = !canStartNew && !outcomeUnknown && spentKeyError === null && !mutation.isPending;
  const locked = mutation.isPending || outcomeUnknown;
  // The latest schedule row, so a WAIVE after PENALTY_EXCEEDS_EFFECTIVE (penalty paid meanwhile) sends what is
  // left now; the row the dialog was opened with stands in until the schedule has loaded.
  const remaining = installments?.find((row) => row.id === target.id)?.penalty_amount ?? target.penalty_amount;
  const shownAmount =
    outcomeUnknown && lastPayload !== null ? lastPayload.amount : type === "WAIVE" ? remaining : amountInput;

  useImperativeHandle(ref, () => ({
    open(next: Installment) {
      if (!unresolved) {
        if (target.id !== next.id) {
          setTarget(next);
          setType("WAIVE");
          setAmountInput("");
          setReasonInput("");
          setAmountError(null);
          setReasonError(null);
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
      // Closing now would hide the outcome of an adjustment that is still in flight.
      return;
    }
    setOpen(next);
  }

  function chooseType(next: PenaltyAdjustmentType) {
    setType(next);
    setAmountError(null);
  }

  function nextPayload(): PenaltyAdjustmentPayload | null {
    if (outcomeUnknown && lastPayload !== null) {
      return lastPayload;
    }
    const amount = validatePenaltyAmount(type, amountInput, remaining);
    const reason = validateReason(reasonInput);
    setAmountError("error" in amount ? amount.error : null);
    setReasonError("error" in reason ? reason.error : null);
    if ("error" in amount || "error" in reason) {
      return null;
    }
    return {
      contract_id: contractId,
      installment_id: target.id,
      adjustment_type: type,
      amount: amount.amount,
      reason: reason.reason,
    };
  }

  async function handleSubmit() {
    if (!canSubmit) {
      return;
    }
    const payload = nextPayload();
    if (payload === null) {
      return;
    }
    setLastPayload(payload);
    setSentWhileUnknown(outcomeUnknown);
    try {
      const adjusted = await mutation.mutateAsync({ payload, idempotencyKey });
      setOpen(false);
      toast.success(`Sisa denda angsuran ke-${target.period_no} kini ${formatMoney(adjusted.effective_penalty)}.`);
      onCompleted();
    } catch {
      // The mutation error renders inside the dialog and stays until the next attempt; the key is kept.
    }
  }

  return (
    <Dialog open={open} onOpenChange={changeOpen}>
      <DialogContent onCloseAutoFocus={onCloseAutoFocus}>
        <DialogHeader>
          <DialogTitle>Denda angsuran ke-{target.period_no}</DialogTitle>
          <DialogDescription>
            Hapus atau kurangi denda angsuran ini. Riwayat denda tetap tercatat, dan penyesuaian tidak dapat
            dibatalkan.
          </DialogDescription>
        </DialogHeader>
        <p className="text-sm">
          Sisa denda: <MoneyDisplay value={remaining} />
        </p>
        {startBlocked ? (
          <Alert>
            <AlertTitle>Penyesuaian tidak dapat dimulai</AlertTitle>
            <AlertDescription>
              Kontrak ini tidak lagi berstatus ACTIVE, sehingga denda tidak dapat disesuaikan.
            </AlertDescription>
          </Alert>
        ) : null}
        {spentKeyError !== null ? (
          <SpentKeyAlert
            title="Penyesuaian denda tidak dicatat"
            error={spentKeyError}
            onRestart={() => onRestart(target)}
          >
            Permintaan ini tidak dapat diulang dengan isian ini: kunci formulirnya sudah dipakai atau tidak berlaku
            lagi, dan penyesuaian sebelumnya mungkin sudah tercatat. Periksa denda di Jadwal dan rekening koran lebih
            dulu, lalu mulai form baru.
          </SpentKeyAlert>
        ) : mutation.isError ? (
          <div className="space-y-2">
            <ErrorAlert error={displayedError(mutation.error)} title="Denda tidak dapat disesuaikan" />
            {outcomeUnknown ? (
              <p className="text-xs text-muted-foreground">
                Hasilnya belum pasti. Coba lagi mengirim permintaan yang sama: denda tidak akan dikurangi dua kali.
              </p>
            ) : null}
          </div>
        ) : null}
        <fieldset className="space-y-1.5" disabled={locked}>
          <legend className="text-sm font-medium">Jenis penyesuaian</legend>
          <div className="flex gap-4 text-sm">
            <label className="flex items-center gap-2">
              <input
                type="radio"
                name="penalty-adjustment-type"
                value="WAIVE"
                checked={(outcomeUnknown && lastPayload !== null ? lastPayload.adjustment_type : type) === "WAIVE"}
                onChange={() => chooseType("WAIVE")}
              />
              Hapus seluruh denda
            </label>
            <label className="flex items-center gap-2">
              <input
                type="radio"
                name="penalty-adjustment-type"
                value="REDUCE"
                checked={(outcomeUnknown && lastPayload !== null ? lastPayload.adjustment_type : type) === "REDUCE"}
                onChange={() => chooseType("REDUCE")}
              />
              Kurangi denda
            </label>
          </div>
        </fieldset>
        <div className="space-y-1.5">
          <Label htmlFor="penalty-amount">Jumlah</Label>
          <Input
            id="penalty-amount"
            inputMode="decimal"
            value={shownAmount}
            readOnly={type === "WAIVE"}
            onChange={(event) => setAmountInput(event.target.value)}
            disabled={locked}
            aria-invalid={amountError !== null}
          />
          {amountError !== null ? (
            <p className="text-xs text-destructive" role="alert">
              {amountError}
            </p>
          ) : type === "REDUCE" && !locked ? (
            <p className="text-xs text-muted-foreground">Maksimal {remaining}.</p>
          ) : null}
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="penalty-reason">Alasan penyesuaian</Label>
          <Textarea
            id="penalty-reason"
            value={reasonInput}
            onChange={(event) => setReasonInput(event.target.value)}
            disabled={locked}
            aria-invalid={reasonError !== null}
          />
          <div className="flex justify-between gap-2">
            {reasonError === null ? (
              <span />
            ) : (
              <p className="text-xs text-destructive" role="alert">
                {reasonError}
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
            <Button onClick={handleSubmit} disabled={mutation.isPending}>
              {mutation.isPending ? "Memproses…" : "Coba lagi"}
            </Button>
          ) : (
            <Button onClick={handleSubmit} disabled={mutation.isPending || !canSubmit}>
              {mutation.isPending ? "Memproses…" : "Simpan"}
            </Button>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/**
 * Waive or reduce an installment's penalty (E5, FE §2.12, ADR-019). Mounted in Contract Detail outside the
 * Tabs, which unmount inactive content, so an operation whose outcome is unknown survives a tab switch; Jadwal
 * rows open it through `ref.open(installment)`. `installments` is the latest schedule, read for the remaining
 * penalty. No operation, and so no key, exists until a row first opens one, or again after a success.
 */
export function PenaltyAdjustmentDialog({
  contractId,
  canStartNew,
  installments,
  returnFocusFallback,
  onUnresolvedChange,
  ref,
}: {
  contractId: string;
  canStartNew: boolean;
  installments?: Installment[];
  returnFocusFallback?: () => HTMLElement | null;
  onUnresolvedChange?: (unresolved: boolean) => void;
  ref?: Ref<OperationDialogHandle<Installment>>;
}) {
  const returnFocus = useReturnFocus(returnFocusFallback);
  const [operation, setOperation] = useState<{ id: number; target: Installment | null; initiallyOpen: boolean }>({
    id: 0,
    target: null,
    initiallyOpen: false,
  });
  const current = useRef<OperationDialogHandle<Installment>>(null);

  useImperativeHandle(ref, () => ({
    open(next: Installment) {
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
    <PenaltyAdjustmentOperation
      key={operation.id}
      ref={current}
      contractId={contractId}
      canStartNew={canStartNew}
      initialTarget={operation.target}
      installments={installments}
      initiallyOpen={operation.initiallyOpen}
      onCloseAutoFocus={returnFocus.restore}
      onUnresolvedChange={onUnresolvedChange}
      onCompleted={() => setOperation((previous) => ({ id: previous.id + 1, target: null, initiallyOpen: false }))}
      onRestart={(target) => setOperation((previous) => ({ id: previous.id + 1, target, initiallyOpen: true }))}
    />
  );
}
