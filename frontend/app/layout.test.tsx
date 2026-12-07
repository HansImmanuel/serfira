import { describe, expect, it, vi } from "vitest";

const fontLoader = vi.hoisted(() =>
  vi.fn((_options: Record<string, unknown>) => ({ className: "font", variable: "font-variable" })),
);
vi.mock("next/font/google", () => ({ Atkinson_Hyperlegible_Next: fontLoader }));

describe("root layout font (ADR-028)", () => {
  it("loads only 400 and 700 and declares its own fallback stack instead of the generated one", async () => {
    // next/font has no fallback metrics for Atkinson Hyperlegible Next, so the generated, size-adjusted fallback
    // fails on every request ("Failed to find font override values"). The layout opts out and names a stack.
    await import("./layout");
    expect(fontLoader).toHaveBeenCalledTimes(1);
    const [options] = fontLoader.mock.calls[0];
    expect(options.weight).toEqual(["400", "700"]);
    expect(options.variable).toBe("--font-sans");
    expect(options.adjustFontFallback).toBe(false);
    expect(options.fallback).toEqual(expect.arrayContaining(["system-ui", "sans-serif"]));
  });
});
