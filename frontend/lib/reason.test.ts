import { describe, expect, it } from "vitest";

import { validateReason } from "@/lib/reason";

describe("validateReason", () => {
  it("rejects whitespace only", () => {
    expect(validateReason("   ")).toEqual({ error: "Alasan wajib diisi." });
  });

  it("trims the reason", () => {
    expect(validateReason("  rusak total  ")).toEqual({ reason: "rusak total" });
  });

  it("accepts exactly 500 characters and rejects 501", () => {
    expect(validateReason("a".repeat(500))).toEqual({ reason: "a".repeat(500) });
    expect(validateReason("a".repeat(501))).toEqual({ error: "Alasan maksimal 500 karakter." });
  });

  it("counts after trimming", () => {
    expect(validateReason(` ${"a".repeat(500)} `)).toEqual({ reason: "a".repeat(500) });
  });
});
