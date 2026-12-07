import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import { describe, expect, it } from "vitest";

import { CONTRAST_PAIRS, DECORATIVE_TOKENS, TOKENS, contrastRatio, type TokenName } from "@/lib/designTokens";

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

  it("mirrors every :root colour in TOKENS", () => {
    const declared = [...rootBlock(GLOBALS_CSS).matchAll(/--([a-z-]+):\s*#[0-9a-f]{6};/gi)].map((match) => match[1]);
    expect(declared.sort()).toEqual(Object.keys(TOKENS).sort());
  });

  it("checks every token in a contrast pair unless it is listed as decorative", () => {
    const paired = new Set(CONTRAST_PAIRS.flatMap(({ fg, bg }) => [fg, bg]));
    const unchecked = (Object.keys(TOKENS) as TokenName[]).filter(
      (name) => !paired.has(name) && !Object.hasOwn(DECORATIVE_TOKENS, name),
    );
    expect(unchecked).toEqual([]);
  });

  it("checks the destructive and primary buttons at rest and on hover", () => {
    const names = CONTRAST_PAIRS.map((entry) => entry.name);
    expect(names).toEqual(
      expect.arrayContaining([
        "destructive-foreground on destructive",
        "destructive-foreground on destructive-hover",
        "primary-foreground on primary",
        "primary-foreground on primary-hover",
      ]),
    );
  });

  it("has no dark theme", () => {
    expect(GLOBALS_CSS).not.toMatch(/^\.dark\s*\{/m);
    expect(GLOBALS_CSS).not.toMatch(/@custom-variant dark/);
  });
});
