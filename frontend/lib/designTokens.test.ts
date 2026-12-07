import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import { describe, expect, it } from "vitest";

import { CONTRAST_PAIRS, TOKENS, contrastRatio } from "@/lib/designTokens";

const GLOBALS_CSS = readFileSync(resolve(__dirname, "../app/globals.css"), "utf8");

function rootBlock(css: string): string {
  const start = css.search(/^:root\s*\{/m);
  return css.slice(start, css.indexOf("}", start));
}

describe("Konsol design tokens (spec §4.2–§4.4)", () => {
  it.each(CONTRAST_PAIRS)("$name meets $min:1", ({ fg, bg, min }) => {
    expect(contrastRatio(TOKENS[fg], TOKENS[bg])).toBeGreaterThanOrEqual(min);
  });

  it("computes the WCAG ratio", () => {
    expect(contrastRatio("#000000", "#FFFFFF")).toBeCloseTo(21, 1);
    expect(contrastRatio("#636F7B", "#EEF1F4")).toBeCloseTo(4.53, 2);
  });

  it("matches every :root value in globals.css", () => {
    const root = rootBlock(GLOBALS_CSS);
    for (const [name, hex] of Object.entries(TOKENS)) {
      expect(root).toMatch(new RegExp(`--${name}:\\s*${hex};`, "i"));
    }
  });

  it("has no dark theme", () => {
    expect(GLOBALS_CSS).not.toMatch(/^\.dark\s*\{/m);
    expect(GLOBALS_CSS).not.toMatch(/@custom-variant dark/);
  });
});
