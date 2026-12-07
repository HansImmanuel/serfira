import { EMPTY_VALUE } from "@/lib/format";
import { cn } from "@/lib/utils";

/** Semantic colour family of a status (ADR-028, spec §4.2). Cobalt is never a status colour. */
export type StatusTone = "success" | "warning" | "danger" | "resolved" | "neutral";

/**
 * Every status the frontend types declare today, contract, installment and payment. A value missing from this
 * table (a status the API adds later, or an unexpected string) falls back to neutral; it is never hidden.
 */
const STATUS_TONES: Record<string, StatusTone> = {
  DRAFT: "neutral",
  ACTIVE: "success",
  CLOSED: "resolved",
  TERMINATED: "neutral",
  PENDING: "neutral",
  PARTIALLY_PAID: "warning",
  PAID: "success",
  OVERDUE: "danger",
  SETTLED: "resolved",
  WRITTEN_OFF: "neutral",
  POSTED: "neutral",
  VOIDED: "danger",
};

/** Statuses whose whole row carries a tint as well as the edge (spec §4.4 layer 2). */
const TINTED_STATUSES = new Set(["OVERDUE"]);

const LABEL_TONE_CLASSES: Record<StatusTone, string> = {
  success: "bg-tint-success text-tone-success-on-tint",
  warning: "bg-tint-warning text-tone-warning",
  danger: "bg-tint-danger text-tone-danger",
  resolved: "bg-tint-resolved text-tone-resolved",
  neutral: "bg-tint-neutral text-tone-neutral",
};

export function statusTone(status: string | null | undefined): StatusTone {
  if (status === null || status === undefined) {
    return "neutral";
  }
  return Object.hasOwn(STATUS_TONES, status) ? STATUS_TONES[status] : "neutral";
}

/**
 * The status label: the status text exactly as the API sends it, in a tinted label. A null, undefined or empty
 * status renders "–" so a label is never blank.
 */
export function StatusLabel({ status, className }: { status: string | null | undefined; className?: string }) {
  const tone = statusTone(status);
  const text = status === null || status === undefined || status === "" ? EMPTY_VALUE : status;
  return (
    <span
      data-tone={tone}
      className={cn(
        "inline-flex h-5 w-fit shrink-0 items-center rounded-sm px-1.5 text-xs leading-4 font-bold whitespace-nowrap",
        LABEL_TONE_CLASSES[tone],
        className,
      )}
    >
      {text}
    </span>
  );
}

/** Row attributes for the status edge and, for overdue rows, the danger tint; styled in `app/globals.css`. */
export function statusRowAttributes(status: string | null | undefined): {
  "data-tone": StatusTone;
  "data-tint"?: "danger";
} {
  const tone = statusTone(status);
  return status !== null && status !== undefined && TINTED_STATUSES.has(status)
    ? { "data-tone": tone, "data-tint": "danger" }
    : { "data-tone": tone };
}
