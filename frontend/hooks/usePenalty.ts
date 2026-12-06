"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";

import { apiFetch } from "@/lib/api";
import type { PenaltyAdjustmentPayload, PenaltyAdjustmentResult } from "@/types/penalty";

export interface AdjustPenaltyCommand {
  payload: PenaltyAdjustmentPayload;
  idempotencyKey: string;
}

/**
 * Waives or reduces an installment's penalty (FE §2.12). The caller owns the `Idempotency-Key` (one per
 * adjustment, ADR-019 addendum), so a retry after a lost response replays the first adjustment and the
 * penalty drops once. The whole `["contract", id]` prefix and the contract list are invalidated once the
 * call settles, success or not, since an adjustment whose response was lost may still have committed.
 */
export function useAdjustPenalty(contractId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ payload, idempotencyKey }: AdjustPenaltyCommand) =>
      apiFetch<PenaltyAdjustmentResult>("/penalty-adjustments", {
        method: "POST",
        headers: { "Idempotency-Key": idempotencyKey },
        body: JSON.stringify(payload),
      }),
    onSettled: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["contract", contractId] }),
        queryClient.invalidateQueries({ queryKey: ["contracts"] }),
      ]);
    },
  });
}
