import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import { SpentKeyAlert } from "@/components/shared/SpentKeyAlert";
import { ApiError } from "@/lib/api";

describe("SpentKeyAlert", () => {
  it("shows the title, the message, the error code and Mulai form baru", () => {
    render(
      <SpentKeyAlert title="Write-off tidak dicatat" error={new ApiError("CONFLICT", "x", 409)} onRestart={vi.fn()}>
        Periksa status kontrak.
      </SpentKeyAlert>,
    );

    const alert = screen.getByRole("alert");
    expect(alert).toHaveTextContent("Write-off tidak dicatat");
    expect(alert).toHaveTextContent("Periksa status kontrak.");
    expect(alert).toHaveTextContent("CONFLICT");
    expect(screen.getByRole("button", { name: "Mulai form baru" })).toBeInTheDocument();
  });

  it("calls onRestart when Mulai form baru is pressed", async () => {
    const onRestart = vi.fn();
    const user = userEvent.setup();
    render(
      <SpentKeyAlert
        title="Kredit tidak diterapkan"
        error={new ApiError("IDEMPOTENCY_KEY_EXPIRED", "x", 409)}
        onRestart={onRestart}
      >
        Periksa riwayat.
      </SpentKeyAlert>,
    );

    await user.click(screen.getByRole("button", { name: "Mulai form baru" }));

    expect(onRestart).toHaveBeenCalledTimes(1);
  });
});
