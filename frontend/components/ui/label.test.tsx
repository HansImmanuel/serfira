import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";

import { Label } from "@/components/ui/label";

describe("Label", () => {
  it("is a 12px regular field label (spec §4.1)", () => {
    render(<Label htmlFor="x">Jumlah Bayar</Label>);
    const label = screen.getByText("Jumlah Bayar");
    expect(label.className).toMatch(/(^|\s)text-xs(\s|$)/);
    expect(label.className).toMatch(/(^|\s)font-normal(\s|$)/);
    expect(label.className).not.toMatch(/text-sm|font-bold/);
  });
});
