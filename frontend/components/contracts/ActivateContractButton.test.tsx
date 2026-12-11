import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("@/lib/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@/lib/api")>();
  return { ...actual, apiFetch: vi.fn() };
});

vi.mock("sonner", () => ({ toast: { success: vi.fn() } }));

import { ActivateContractButton } from "@/components/contracts/ActivateContractButton";
import { ApiError, apiFetch } from "@/lib/api";

import { renderWithQueryClient } from "../../test/utils";

const PATH = "/contracts/c1/activate";

function calls() {
  return vi.mocked(apiFetch).mock.calls.filter(([path]) => path === PATH);
}

async function activate(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole("button", { name: "Aktifkan" }));
  await user.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Aktifkan kontrak" }));
}

describe("ActivateContractButton", () => {
  beforeEach(() => {
    vi.mocked(apiFetch).mockReset();
  });

  it("sends the version of the draft the operator is looking at", async () => {
    vi.mocked(apiFetch).mockResolvedValue({});
    const user = userEvent.setup();
    renderWithQueryClient(<ActivateContractButton contractId="c1" plannedStartDate="2026-01-31" version={3} />);

    await activate(user);

    await waitFor(() => expect(calls()).toHaveLength(1));
    expect(calls()[0]?.[1]?.method).toBe("POST");
    expect(JSON.parse(String(calls()[0]?.[1]?.body))).toEqual({ version: 3 });
  });

  it("keeps the dialog open with the conflict when the draft changed meanwhile", async () => {
    vi.mocked(apiFetch).mockRejectedValue(
      new ApiError("CONCURRENT_MODIFICATION", "Contract changed since it was read; refresh and retry", 409),
    );
    const user = userEvent.setup();
    renderWithQueryClient(<ActivateContractButton contractId="c1" plannedStartDate="2026-01-31" version={0} />);

    await activate(user);

    const dialog = await screen.findByRole("dialog");
    expect(await within(dialog).findByText("Aktivasi gagal")).toBeInTheDocument();
  });
});
