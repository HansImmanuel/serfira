import { useCallback, useEffect, useRef } from "react";

/**
 * Focus return for a dialog opened without a `DialogTrigger` (FE §2.11, §2.12). Radix returns focus to the
 * trigger on close, and these dialogs have none, so focus would fall to the page body and a keyboard user would
 * lose their place in the table. `capture` records the element that asked the dialog to open (a row button);
 * `restore`, passed as `onCloseAutoFocus`, focuses it again, or `fallback()` when that button is gone, as after a
 * successful write removes it.
 */
export function useReturnFocus(fallback?: () => HTMLElement | null) {
  const opener = useRef<HTMLElement | null>(null);
  const fallbackRef = useRef(fallback);
  useEffect(() => {
    fallbackRef.current = fallback;
  });

  const capture = useCallback(() => {
    const active = typeof document === "undefined" ? null : document.activeElement;
    opener.current = active instanceof HTMLElement && active !== document.body ? active : null;
  }, []);

  const restore = useCallback((event: Event) => {
    event.preventDefault();
    const target = opener.current?.isConnected ? opener.current : (fallbackRef.current?.() ?? null);
    target?.focus();
  }, []);

  return { capture, restore };
}
