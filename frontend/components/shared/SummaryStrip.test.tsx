import { render, screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";

import { SummaryStrip } from "@/components/shared/SummaryStrip";

describe("SummaryStrip (spec §4.5)", () => {
  it("names each cell and shows its secondary lines", () => {
    render(<SummaryStrip items={[{ label: "NPL", value: "3,2%", lines: ["Rp 1.000 · 2 kontrak"] }]} />);
    const cell = screen.getByRole("group", { name: "NPL" });
    expect(within(cell).getByText("3,2%")).toBeInTheDocument();
    expect(within(cell).getByText("Rp 1.000 · 2 kontrak")).toBeInTheDocument();
  });

  it("gives every cell its own top and left divider, so wrapped lines are divided like the first", () => {
    render(
      <SummaryStrip
        items={[
          { label: "A", value: "1" },
          { label: "B", value: "2" },
        ]}
      />,
    );
    const cells = screen.getAllByRole("group");
    for (const cell of cells) {
      expect(cell.className).toMatch(/(^|\s)border-t(\s|$)/);
      expect(cell.className).toMatch(/(^|\s)border-l(\s|$)/);
    }
    const row = cells[0].parentElement as HTMLElement;
    expect(row.className).not.toMatch(/divide-x/);
    expect(row.className).toMatch(/-mt-px/);
    expect(row.className).toMatch(/-ml-px/);
  });

  it("keeps a value whole when it fits and wraps it rather than clipping when it is wider than the strip", () => {
    render(<SummaryStrip items={[{ label: "Plafon", value: "Rp 99.999.999.999.999.999" }]} />);
    const cell = screen.getByRole("group", { name: "Plafon" });
    const value = within(cell).getByText("Rp 99.999.999.999.999.999");
    // break-word keeps the number's full width as the cell's minimum, so a wide amount moves its cell to its own
    // line; it only breaks the number when even a full-width line is too narrow. anywhere/break-all would let a
    // cell shrink and split the digits even when the number fits; nowrap would let the frame clip it.
    expect(value.className).toMatch(/(^|\s)wrap-break-word(\s|$)/);
    expect(value.className).not.toMatch(/whitespace-nowrap|break-all|overflow-wrap:anywhere|wrap-anywhere/);
    // No explicit min-width (it would override the content minimum); max-w-full caps that minimum at the strip
    // width so an over-wide value wraps inside its cell instead of overflowing the clipped frame.
    expect(cell.className).not.toMatch(/(^|\s)min-w-/);
    expect(cell.className).toMatch(/(^|\s)basis-44(\s|$)/);
    expect(cell.className).toMatch(/(^|\s)grow(\s|$)/);
    expect(cell.className).toMatch(/(^|\s)max-w-full(\s|$)/);
  });

  it("renders one skeleton per cell while loading", () => {
    render(<SummaryStrip items={[]} loading skeletonCount={5} skeletonTestId="metric-skeleton" />);
    expect(screen.getAllByTestId("metric-skeleton")).toHaveLength(5);
  });

  it("defaults the skeleton count to the number of items", () => {
    render(
      <SummaryStrip
        items={[
          { label: "A", value: "1" },
          { label: "B", value: "2" },
        ]}
        loading
        skeletonTestId="cell-skeleton"
      />,
    );
    expect(screen.getAllByTestId("cell-skeleton")).toHaveLength(2);
    expect(screen.queryByRole("group", { name: "A" })).not.toBeInTheDocument();
  });
});
