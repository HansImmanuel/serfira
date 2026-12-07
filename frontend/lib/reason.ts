/** The most characters a write reason may have: the API's `@Size(max = 500)` on write-off, void and penalty. */
export const REASON_MAX_LENGTH = 500;

/**
 * Trims a write reason and checks it against the API's `@NotBlank @Size(max = 500)`. `String.length()` on the
 * server counts UTF-16 code units, exactly like `String.prototype.length` here, so the limits agree. The void
 * API keeps its reason optional; the screen requires one all the same (FE §2.11).
 */
export function validateReason(input: string): { reason: string } | { error: string } {
  const reason = input.trim();
  if (reason.length === 0) {
    return { error: "Alasan wajib diisi." };
  }
  if (reason.length > REASON_MAX_LENGTH) {
    return { error: `Alasan maksimal ${REASON_MAX_LENGTH} karakter.` };
  }
  return { reason };
}
