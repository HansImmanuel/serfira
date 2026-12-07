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
