import { render, screen } from "@testing-library/react";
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

  it("renders outside production", () => {
    vi.stubEnv("NODE_ENV", "development");
    render(StyleGuidePage());
    expect(screen.getByRole("heading", { level: 1 })).toBeInTheDocument();
  });

  it("shows an unmapped status with the neutral fallback", () => {
    vi.stubEnv("NODE_ENV", "development");
    render(StyleGuidePage());
    expect(screen.getByText("SOMETHING_NEW")).toHaveAttribute("data-tone", "neutral");
  });
});
