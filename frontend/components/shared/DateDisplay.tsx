"use client";

import { formatDate } from "@/lib/format";
import { cn } from "@/lib/utils";

/** Business date in the Jakarta calendar (FE §3.2), never shifted by the browser's zone. */
export function DateDisplay({ value, className }: { value: string | null | undefined; className?: string }) {
  return <span className={cn("num", className)}>{formatDate(value)}</span>;
}
