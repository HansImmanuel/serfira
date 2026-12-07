import type { ReactNode } from "react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import type { ApiError } from "@/lib/api";

/**
 * The answer to a keyed write whose `Idempotency-Key` is spent (`isSpentKeyError`, ADR-017): the same key can
 * no longer carry this request, and the earlier attempt may have committed. The form never resubmits; the
 * operator checks the outcome (the message says where) and then starts a new form, which mints a new key.
 */
export function SpentKeyAlert({
  title,
  error,
  onRestart,
  children,
}: {
  title: string;
  error: ApiError;
  onRestart: () => void;
  children: ReactNode;
}) {
  return (
    <Alert variant="destructive">
      <AlertTitle>{title}</AlertTitle>
      <AlertDescription>
        <span>{children}</span>
        <span className="num ml-2 text-xs text-muted-foreground">{error.code}</span>
        <Button type="button" variant="outline" size="sm" className="mt-2" onClick={onRestart}>
          Mulai form baru
        </Button>
      </AlertDescription>
    </Alert>
  );
}
