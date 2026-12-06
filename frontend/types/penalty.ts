/** Wire types for the penalty waive/reduce write (FE §2.12, ADR-019), snake_case to match the API. */

import type { Money } from "@/types/contract";

export type PenaltyAdjustmentType = "WAIVE" | "REDUCE";

/** `POST /penalty-adjustments` body. The approver is the signed-in user, never a request field. */
export interface PenaltyAdjustmentPayload {
  contract_id: string;
  installment_id: string;
  adjustment_type: PenaltyAdjustmentType;
  amount: Money;
  reason: string;
}

/** The recorded adjustment and the installment's remaining effective penalty after it; also what a replay returns. */
export interface PenaltyAdjustmentResult {
  id: string;
  installment_id: string;
  adjustment_type: PenaltyAdjustmentType;
  amount: Money;
  reason: string;
  approved_by: string;
  created_at: string;
  effective_penalty: Money;
}
