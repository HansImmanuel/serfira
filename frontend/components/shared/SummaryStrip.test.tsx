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

  it("never breaks a value between digits: the value stays on one line and its cell grows to fit it", () => {
    render(<SummaryStrip items={[{ label: "Plafon", value: "Rp 99.999.999.999.999.999" }]} />);
    const cell = screen.getByRole("group", { name: "Plafon" });
    const value = within(cell).getByText("Rp 99.999.999.999.999.999");
    expect(value.className).toMatch(/(^|\s)whitespace-nowrap(\s|$)/);
    expect(value.className).not.toMatch(/break-words|break-all|overflow-wrap/);
    // An explicit min-width would cap the cell below its content; the 11rem basis plus the flex item's automatic
    // minimum (its content) lets a wide value move its cell onto its own line instead.
    expect(cell.className).not.toMatch(/(^|\s)min-w-/);
    expect(cell.className).toMatch(/(^|\s)basis-44(\s|$)/);
    expect(cell.className).toMatch(/(^|\s)grow(\s|$)/);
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
