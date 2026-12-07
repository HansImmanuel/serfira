import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, resolve } from "node:path";

import { describe, expect, it } from "vitest";

const ROOT = resolve(__dirname, "..");
// app/layout.tsx loads Atkinson Hyperlegible Next at 400 and 700 only (ADR-028 D3).
const UNLOADED_WEIGHT = /\bfont-(thin|extralight|light|medium|semibold|extrabold|black)\b/;

function sourceFiles(dir: string): string[] {
  return readdirSync(dir).flatMap((entry) => {
    const path = join(dir, entry);
    if (statSync(path).isDirectory()) return sourceFiles(path);
    return /\.tsx?$/.test(entry) && !/\.test\.tsx?$/.test(entry) ? [path] : [];
  });
}

describe("font weights", () => {
  it("uses only the weights the font loads (400 and 700)", () => {
    const offenders = ["app", "components"]
      .flatMap((dir) => sourceFiles(join(ROOT, dir)))
      .filter((file) => UNLOADED_WEIGHT.test(readFileSync(file, "utf8")))
      .map((file) => file.slice(ROOT.length + 1));
    expect(offenders).toEqual([]);
  });
});
