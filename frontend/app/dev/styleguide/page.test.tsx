import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";

import StyleGuidePage from "./page";

vi.mock("next/navigation", () => ({
  notFound: vi.fn(() => {
    throw new Error("NEXT_NOT_FOUND");
  }),
}));

describe("/dev/styleguide (spec §4.9)", () => {
  afterEach(() => {
    vi.unstubAllEnvs();
  });

  it("is not reachable in production", () => {
    vi.stubEnv("NODE_ENV", "production");
    expect(() => StyleGuidePage()).toThrow("NEXT_NOT_FOUND");
  });

  it.each(["test", ""])("is not reachable when NODE_ENV is %j (only development renders it)", (value) => {
    vi.stubEnv("NODE_ENV", value);
    expect(() => StyleGuidePage()).toThrow("NEXT_NOT_FOUND");
  });

  it("renders in development", () => {
    vi.stubEnv("NODE_ENV", "development");
    render(StyleGuidePage());
    expect(screen.getByRole("heading", { level: 1 })).toBeInTheDocument();
  });

  it("shows an unmapped status with the neutral fallback", () => {
    vi.stubEnv("NODE_ENV", "development");
    render(StyleGuidePage());
    expect(screen.getByText("SOMETHING_NEW")).toHaveAttribute("data-tone", "neutral");
  });

  it("closes the sample dialog from its footer Close button", async () => {
    vi.stubEnv("NODE_ENV", "development");
    const user = userEvent.setup();
    render(StyleGuidePage());
    await user.click(screen.getByRole("button", { name: "Open dialog" }));
    const dialog = screen.getByRole("dialog");
    const footer = dialog.querySelector('[data-slot="dialog-footer"]') as HTMLElement;
    await user.click(within(footer).getByRole("button", { name: "Close" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });
});
