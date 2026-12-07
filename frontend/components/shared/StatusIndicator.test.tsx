import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";

import { InstallmentStatusBadge } from "@/components/contracts/ContractStatusBadge";
import { StatusLabel, statusRowAttributes, statusTone } from "@/components/shared/StatusIndicator";

describe("status indicator (spec §4.2 mapping, §4.5)", () => {
  it.each([
    ["DRAFT", "neutral"],
    ["ACTIVE", "success"],
    ["CLOSED", "resolved"],
    ["TERMINATED", "neutral"],
    ["PENDING", "neutral"],
    ["PARTIALLY_PAID", "warning"],
    ["PAID", "success"],
    ["OVERDUE", "danger"],
    ["SETTLED", "resolved"],
    ["WRITTEN_OFF", "neutral"],
    ["POSTED", "neutral"],
    ["VOIDED", "danger"],
  ])("%s maps to %s", (status, tone) => {
    expect(statusTone(status)).toBe(tone);
  });

  it("falls back to neutral and shows an unknown status exactly as received", () => {
    render(<StatusLabel status="RESTRUCTURED_X" />);
    expect(screen.getByText("RESTRUCTURED_X")).toHaveAttribute("data-tone", "neutral");
  });

  it("never renders an empty label", () => {
    render(<StatusLabel status={null} />);
    expect(screen.getByText("–")).toHaveAttribute("data-tone", "neutral");
  });

  it("tints only overdue rows", () => {
    expect(statusRowAttributes("OVERDUE")).toEqual({ "data-tone": "danger", "data-tint": "danger" });
    expect(statusRowAttributes("VOIDED")).toEqual({ "data-tone": "danger" });
    expect(statusRowAttributes("SOMETHING_NEW")).toEqual({ "data-tone": "neutral" });
  });

  it("keeps the domain text and the strike-through", () => {
    render(<InstallmentStatusBadge status="WRITTEN_OFF" />);
    expect(screen.getByText("WRITTEN_OFF")).toHaveClass("line-through");
  });
});
