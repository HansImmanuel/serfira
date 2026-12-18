import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("@/lib/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@/lib/api")>();
  return { ...actual, apiFetch: vi.fn() };
});

vi.mock("sonner", () => ({ toast: { success: vi.fn() } }));

import { ActivateContractButton } from "@/components/contracts/ActivateContractButton";
import { useContract } from "@/hooks/useContract";
import { ApiError, apiFetch } from "@/lib/api";
import type { Contract } from "@/types/contract";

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

  it("shows a non-conflict failure inside the dialog and keeps it open for a retry", async () => {
    vi.mocked(apiFetch).mockRejectedValue(new ApiError("CONTRACT_STATE_INVALID", "Kontrak sudah aktif", 409));
    const user = userEvent.setup();
    renderWithQueryClient(<ActivateContractButton contractId="c1" plannedStartDate="2026-01-31" version={0} />);

    await activate(user);

    const dialog = await screen.findByRole("dialog");
    expect(await within(dialog).findByText("Aktivasi gagal")).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Aktifkan kontrak" })).toBeEnabled();
  });

  it("after a version conflict, reloads the draft and activates only after a new confirmation", async () => {
    let reads = 0;
    let activations = 0;
    vi.mocked(apiFetch).mockImplementation(async (path: string) => {
      if (path === "/contracts/c1") {
        reads += 1;
        // Another operator updated the draft: the reload returns version 1 and a new planned date.
        return reads === 1 ? draft(0, "2026-01-31") : draft(1, "2026-02-15");
      }
      if (path === PATH) {
        activations += 1;
        if (activations === 1) {
          throw new ApiError("CONCURRENT_MODIFICATION", "Contract changed since it was read", 409);
        }
        return draft(2, "2026-02-15");
      }
      throw new Error(`unexpected call ${path}`);
    });
    const user = userEvent.setup();
    renderWithQueryClient(<DetailHarness />);

    await activate(user);

    // The conflict offers a reload, not a retry with the same stale version.
    const dialog = await screen.findByRole("dialog");
    expect(await within(dialog).findByText("Data kontrak sudah berubah")).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Aktifkan kontrak" })).toBeDisabled();

    await user.click(within(dialog).getByRole("button", { name: "Muat ulang data" }));

    // The reload fetches the current draft and closes the dialog without activating.
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(reads).toBe(2);
    expect(calls()).toHaveLength(1);

    // The operator confirms again, now against the reloaded terms and version.
    await user.click(await screen.findByRole("button", { name: "Aktifkan" }));
    expect(await within(screen.getByRole("dialog")).findByText(/15 Feb 2026|15\/02\/2026|2026-02-15/)).toBeInTheDocument();
    await user.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Aktifkan kontrak" }));

    await waitFor(() => expect(calls()).toHaveLength(2));
    expect(JSON.parse(String(calls()[1]?.[1]?.body))).toEqual({ version: 1 });
  });

  it("keeps the conflict and the dialog open when the reload fails, and reloads on a retry", async () => {
    let contractDown = false;
    let reads = 0;
    let activations = 0;
    vi.mocked(apiFetch).mockImplementation(async (path: string) => {
      if (path === "/contracts/c1") {
        if (contractDown) {
          throw new ApiError("INTERNAL_ERROR", "Server sedang bermasalah.", 503);
        }
        reads += 1;
        return reads === 1 ? draft(0, "2026-01-31") : draft(1, "2026-02-15");
      }
      if (path === PATH) {
        activations += 1;
        if (activations === 1) {
          throw new ApiError("CONCURRENT_MODIFICATION", "Contract changed since it was read", 409);
        }
        return draft(2, "2026-02-15");
      }
      throw new Error(`unexpected call ${path}`);
    });
    const user = userEvent.setup();
    renderWithQueryClient(<DetailHarness />);

    await activate(user);
    const dialog = await screen.findByRole("dialog");
    expect(await within(dialog).findByText("Data kontrak sudah berubah")).toBeInTheDocument();

    contractDown = true;
    await user.click(within(dialog).getByRole("button", { name: "Muat ulang data" }));

    // The failed reload is reported, and nothing else changes: the dialog stays open on the conflict, which
    // still blocks an activation with the stale version, and the reload can be tried again.
    expect(await within(dialog).findByText("Data kontrak gagal dimuat ulang")).toBeInTheDocument();
    expect(within(dialog).getByText("Data kontrak sudah berubah")).toBeInTheDocument();
    const confirm = within(dialog).getByRole("button", { name: "Aktifkan kontrak" });
    expect(confirm).toBeDisabled();
    await user.click(confirm);
    expect(calls()).toHaveLength(1);

    contractDown = false;
    await user.click(within(dialog).getByRole("button", { name: "Muat ulang data" }));

    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(calls()).toHaveLength(1);

    // The operator confirms again: the old failure is gone and the reloaded version is sent.
    await user.click(await screen.findByRole("button", { name: "Aktifkan" }));
    const reopened = screen.getByRole("dialog");
    expect(within(reopened).queryByText("Data kontrak gagal dimuat ulang")).not.toBeInTheDocument();
    expect(within(reopened).queryByText("Data kontrak sudah berubah")).not.toBeInTheDocument();
    await user.click(within(reopened).getByRole("button", { name: "Aktifkan kontrak" }));

    await waitFor(() => expect(calls()).toHaveLength(2));
    expect(JSON.parse(String(calls()[1]?.[1]?.body))).toEqual({ version: 1 });
  });
});

/** The detail page's wiring: the button gets the version of the contract the page has loaded. */
function DetailHarness() {
  const { data } = useContract("c1");
  if (data === undefined) {
    return null;
  }
  return <ActivateContractButton contractId="c1" plannedStartDate={data.planned_start_date} version={data.version} />;
}

function draft(version: number, plannedStartDate: string): Contract {
  return { id: "c1", status: "DRAFT", planned_start_date: plannedStartDate, version } as Contract;
}
