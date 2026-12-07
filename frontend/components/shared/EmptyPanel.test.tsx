import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";

import { EmptyPanel } from "@/components/shared/EmptyPanel";

describe("EmptyPanel (spec §4.5: structure only, no copy of its own)", () => {
  it("shows only the message it is given", () => {
    const { container } = render(<EmptyPanel message="Belum ada pembayaran untuk kontrak ini." />);
    expect(container).toHaveTextContent(/^Belum ada pembayaran untuk kontrak ini\.$/);
  });

  it("renders the action only when one is given", () => {
    render(<EmptyPanel message="Kosong." action={<button type="button">Muat ulang</button>} />);
    expect(screen.getByRole("button", { name: "Muat ulang" })).toBeInTheDocument();
  });
});
