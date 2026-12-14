import { QueryClientProvider } from "@tanstack/react-query";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("@/lib/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@/lib/api")>();
  return { ...actual, apiFetch: vi.fn() };
});

vi.mock("@/lib/idempotency", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@/lib/idempotency")>();
  return { ...actual, newIdempotencyKey: vi.fn() };
});

vi.mock("sonner", () => ({ toast: { success: vi.fn() } }));

import { toast } from "sonner";

import { WriteOffDialog } from "@/components/contracts/WriteOffDialog";
import { useContract } from "@/hooks/useContract";
import { ApiError, apiFetch } from "@/lib/api";
import { formatMoney } from "@/lib/format";
import { newIdempotencyKey } from "@/lib/idempotency";
import type { Contract, WriteOffResult } from "@/types/contract";

import { renderWithQueryClient } from "../../test/utils";

const PATH = "/contracts/c1/write-off";

function result(): WriteOffResult {
  return {
    contract_id: "c1",
    contract_no: "MF-202611-0001",
    status: "TERMINATED",
    write_off_reason: "rusak total",
    written_off_at: "2026-11-27T10:00:00+07:00",
    total_written_off: "7500000.00",
    installments: [{ installment_id: "i1", period_no: 3, written_off_amount: "7500000.00" }],
  };
}

function calls() {
  return vi.mocked(apiFetch).mock.calls.filter(([path]) => path === PATH);
}

function sentKey(index: number): string | undefined {
  return calls()[index]?.[1]?.headers?.["Idempotency-Key"];
}

function sentBody(index: number): unknown {
  return JSON.parse(String(calls()[index]?.[1]?.body));
}

function dialog() {
  return screen.getByRole("dialog");
}

function renderDialog(canStartNew = true) {
  return renderWithQueryClient(
    <WriteOffDialog contractId="c1" contractNo="MF-202611-0001" canStartNew={canStartNew} version={3} />,
  );
}

async function openDialog(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole("button", { name: "Write-off" }));
  await screen.findByRole("dialog");
}

async function typeReason(user: ReturnType<typeof userEvent.setup>, text: string) {
  await user.type(within(dialog()).getByLabelText("Alasan write-off"), text);
}

async function submit(user: ReturnType<typeof userEvent.setup>) {
  await user.click(within(dialog()).getByRole("button", { name: "Write-off sekarang" }));
}

describe("WriteOffDialog", () => {
  beforeEach(() => {
    vi.mocked(apiFetch).mockReset();
    vi.mocked(toast.success).mockClear();
    let issued = 0;
    vi.mocked(newIdempotencyKey).mockImplementation(() => `key-${++issued}`);
  });

  it("sends the trimmed reason with one key and reports the written-off total", async () => {
    vi.mocked(apiFetch).mockResolvedValue(result() as never);
    const user = userEvent.setup();
    renderDialog();

    await openDialog(user);
    expect(dialog()).toHaveTextContent("Write-off kontrak MF-202611-0001");
    expect(dialog()).toHaveTextContent(
      "Seluruh sisa piutang dihapusbukukan dan kontrak menjadi TERMINATED. Tindakan ini tidak dapat dibatalkan.",
    );
    expect(dialog()).toHaveTextContent("0/500");
    await typeReason(user, "  rusak total  ");
    expect(dialog()).toHaveTextContent("11/500");
    await submit(user);

    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(calls()).toHaveLength(1);
    expect(apiFetch).toHaveBeenCalledWith(PATH, {
      method: "POST",
      headers: { "Idempotency-Key": "key-1" },
      body: '{"reason":"rusak total","version":3}',
    });
    expect(toast.success).toHaveBeenCalledWith(
      `Kontrak MF-202611-0001 di-write-off: ${formatMoney("7500000.00")}.`,
    );
  });

  it("shows the field error and sends nothing for a blank reason", async () => {
    const user = userEvent.setup();
    renderDialog();

    await openDialog(user);
    await typeReason(user, "   ");
    expect(dialog()).toHaveTextContent("0/500");
    await submit(user);

    expect(within(dialog()).getByRole("alert")).toHaveTextContent("Alasan wajib diisi.");
    expect(calls()).toHaveLength(0);
  });

  it("keeps the key and the reason locked after a lost response", async () => {
    vi.mocked(apiFetch)
      .mockRejectedValueOnce(new TypeError("Failed to fetch"))
      .mockResolvedValueOnce(result() as never);
    const user = userEvent.setup();
    const view = renderDialog();

    await openDialog(user);
    await typeReason(user, "  rusak total  ");
    await submit(user);
    expect(await within(dialog()).findByText("Failed to fetch")).toBeInTheDocument();
    expect(within(dialog()).getByLabelText("Alasan write-off")).toBeDisabled();

    // The write-off committed; the refetched contract is TERMINATED, so a new one is no longer offered,
    // and its version moved on.
    view.rerender(
      <QueryClientProvider client={view.queryClient}>
        <WriteOffDialog contractId="c1" contractNo="MF-202611-0001" canStartNew={false} version={4} />
      </QueryClientProvider>,
    );
    expect(within(dialog()).getByLabelText("Alasan write-off")).toBeDisabled();

    // Closing and reopening keeps the unresolved operation reachable.
    await user.click(within(dialog()).getByRole("button", { name: "Batal" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    await user.click(screen.getByRole("button", { name: "Write-off" }));
    expect(within(await screen.findByRole("dialog")).getByText("Failed to fetch")).toBeInTheDocument();

    await user.click(within(dialog()).getByRole("button", { name: "Coba lagi" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());

    expect(calls()).toHaveLength(2);
    expect(sentKey(0)).toBe("key-1");
    expect(sentKey(1)).toBe("key-1");
    // The retry resends the version of the first attempt, not the refetched one: the same key with another
    // body would be refused instead of replaying the stored result.
    expect(sentBody(0)).toEqual({ reason: "rusak total", version: 3 });
    expect(sentBody(1)).toEqual({ reason: "rusak total", version: 3 });
    expect(toast.success).toHaveBeenCalledTimes(1);
  });

  it("does not say a write-off cannot start while the retry of a lost response is in flight", async () => {
    vi.mocked(apiFetch)
      .mockRejectedValueOnce(new TypeError("Failed to fetch"))
      .mockReturnValueOnce(new Promise(() => {}));
    const user = userEvent.setup();
    const view = renderDialog();

    await openDialog(user);
    await typeReason(user, "rusak total");
    await submit(user);
    expect(await within(dialog()).findByText("Failed to fetch")).toBeInTheDocument();
    view.rerender(
      <QueryClientProvider client={view.queryClient}>
        <WriteOffDialog contractId="c1" contractNo="MF-202611-0001" canStartNew={false} version={4} />
      </QueryClientProvider>,
    );

    await user.click(within(dialog()).getByRole("button", { name: "Coba lagi" }));
    await within(dialog()).findByRole("button", { name: "Memproses…" });

    expect(within(dialog()).queryByText("Write-off tidak dapat dimulai")).not.toBeInTheDocument();
  });

  it("treats a 503 as an unknown outcome and retries with the same key", async () => {
    vi.mocked(apiFetch)
      .mockRejectedValueOnce(new ApiError("SERVICE_UNAVAILABLE", "Layanan tidak tersedia", 503))
      .mockResolvedValueOnce(result() as never);
    const user = userEvent.setup();
    renderDialog();

    await openDialog(user);
    await typeReason(user, "rusak total");
    await submit(user);

    expect(await within(dialog()).findByText("Layanan tidak tersedia")).toBeInTheDocument();
    expect(within(dialog()).getByLabelText("Alasan write-off")).toBeDisabled();
    expect(within(dialog()).queryByRole("button", { name: "Write-off sekarang" })).not.toBeInTheDocument();
    await user.click(within(dialog()).getByRole("button", { name: "Coba lagi" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());

    expect(calls()).toHaveLength(2);
    expect(sentKey(0)).toBe("key-1");
    expect(sentKey(1)).toBe("key-1");
    expect(sentBody(1)).toEqual({ reason: "rusak total", version: 3 });
  });

  it("offers only a same-key retry after a session change", async () => {
    vi.mocked(apiFetch)
      .mockRejectedValueOnce(
        new ApiError("SESSION_CHANGED", "Sesi berubah saat permintaan berlangsung. Silakan ulangi.", 401),
      )
      .mockResolvedValueOnce(result() as never);
    const user = userEvent.setup();
    renderDialog();

    await openDialog(user);
    await typeReason(user, "rusak total");
    await submit(user);

    expect(
      await within(dialog()).findByText("Sesi berubah saat permintaan berlangsung. Silakan ulangi."),
    ).toBeInTheDocument();
    expect(within(dialog()).getByLabelText("Alasan write-off")).toBeDisabled();
    expect(within(dialog()).queryByRole("button", { name: "Write-off sekarang" })).not.toBeInTheDocument();
    await user.click(within(dialog()).getByRole("button", { name: "Coba lagi" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());

    expect(calls()).toHaveLength(2);
    expect(sentKey(1)).toBe(sentKey(0));
    expect(sentBody(1)).toEqual(sentBody(0));
  });

  it("keeps an earlier unknown outcome when the retry is turned away with 401", async () => {
    vi.mocked(apiFetch)
      .mockRejectedValueOnce(new TypeError("Failed to fetch"))
      .mockRejectedValueOnce(new ApiError("UNAUTHORIZED", "Sesi berakhir", 401))
      .mockResolvedValueOnce(result() as never);
    const user = userEvent.setup();
    const view = renderDialog();

    await openDialog(user);
    await typeReason(user, "rusak total");
    await submit(user);
    await within(dialog()).findByText("Failed to fetch");
    await user.click(within(dialog()).getByRole("button", { name: "Coba lagi" }));

    // The 401 never reached the write-off, so the first attempt may still have committed.
    expect(await within(dialog()).findByText("Sesi berakhir")).toBeInTheDocument();
    expect(within(dialog()).getByText(/Hasilnya belum pasti/)).toBeInTheDocument();
    expect(within(dialog()).getByLabelText("Alasan write-off")).toBeDisabled();
    expect(within(dialog()).queryByRole("button", { name: "Write-off sekarang" })).not.toBeInTheDocument();

    // It stays reachable once the refetched contract is TERMINATED and the dialog is closed.
    view.rerender(
      <QueryClientProvider client={view.queryClient}>
        <WriteOffDialog contractId="c1" contractNo="MF-202611-0001" canStartNew={false} version={4} />
      </QueryClientProvider>,
    );
    await user.click(within(dialog()).getByRole("button", { name: "Batal" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    await user.click(screen.getByRole("button", { name: "Write-off" }));
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Coba lagi" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());

    expect(calls()).toHaveLength(3);
    expect([sentKey(0), sentKey(1), sentKey(2)]).toEqual(["key-1", "key-1", "key-1"]);
    expect(sentBody(2)).toEqual({ reason: "rusak total", version: 3 });
  });

  it("settles an earlier unknown outcome when the retry gets a definite 4xx", async () => {
    vi.mocked(apiFetch)
      .mockRejectedValueOnce(new TypeError("Failed to fetch"))
      .mockRejectedValueOnce(new ApiError("CONTRACT_STATE_INVALID", "Kontrak tidak berstatus ACTIVE.", 409));
    const user = userEvent.setup();
    renderDialog();

    await openDialog(user);
    await typeReason(user, "rusak total");
    await submit(user);
    await within(dialog()).findByText("Failed to fetch");
    await user.click(within(dialog()).getByRole("button", { name: "Coba lagi" }));

    expect(await within(dialog()).findByText("Kontrak tidak berstatus ACTIVE.")).toBeInTheDocument();
    expect(within(dialog()).queryByText(/Hasilnya belum pasti/)).not.toBeInTheDocument();
    expect(within(dialog()).getByLabelText("Alasan write-off")).toBeEnabled();
    expect(within(dialog()).queryByRole("button", { name: "Coba lagi" })).not.toBeInTheDocument();
  });

  it("CONTRACT_STATE_INVALID is definitive", async () => {
    vi.mocked(apiFetch).mockRejectedValue(
      new ApiError("CONTRACT_STATE_INVALID", "Kontrak tidak berstatus ACTIVE.", 409),
    );
    const user = userEvent.setup();
    renderDialog();

    await openDialog(user);
    await typeReason(user, "rusak total");
    await submit(user);

    expect(await within(dialog()).findByText("Kontrak tidak berstatus ACTIVE.")).toBeInTheDocument();
    expect(within(dialog()).getByLabelText("Alasan write-off")).toBeEnabled();
    expect(within(dialog()).queryByRole("button", { name: "Coba lagi" })).not.toBeInTheDocument();
    expect(within(dialog()).getByRole("button", { name: "Write-off sekarang" })).toBeEnabled();
  });

  it("after a version conflict, reloads the contract and sends its new version with the same key", async () => {
    let reads = 0;
    let writeOffs = 0;
    vi.mocked(apiFetch).mockImplementation(async (path: string) => {
      if (path === "/contracts/c1") {
        reads += 1;
        // Another operator changed the contract after this page loaded: the reload returns version 4.
        return activeContract(reads === 1 ? 3 : 4);
      }
      if (path === PATH) {
        writeOffs += 1;
        if (writeOffs === 1) {
          throw new ApiError("CONCURRENT_MODIFICATION", "Contract changed since it was read", 409);
        }
        return result();
      }
      throw new Error(`unexpected call ${path}`);
    });
    const user = userEvent.setup();
    renderWithQueryClient(<DetailHarness />);

    await openDialog(user);
    await typeReason(user, "rusak total");
    await submit(user);

    // The conflict offers a reload, not a retry with the same stale version.
    expect(await within(dialog()).findByText("Data kontrak sudah berubah")).toBeInTheDocument();
    expect(within(dialog()).getByRole("button", { name: "Write-off sekarang" })).toBeDisabled();

    await user.click(within(dialog()).getByRole("button", { name: "Muat ulang data" }));

    // The reload fetches the current contract and closes the dialog without writing off.
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(reads).toBeGreaterThanOrEqual(2);
    expect(calls()).toHaveLength(1);

    // The operator confirms again. The reason is kept, and the key too: the refused attempt stored nothing.
    await openDialog(user);
    expect(within(dialog()).getByLabelText("Alasan write-off")).toHaveValue("rusak total");
    expect(within(dialog()).queryByText("Data kontrak sudah berubah")).not.toBeInTheDocument();
    await submit(user);

    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(calls()).toHaveLength(2);
    expect(sentKey(1)).toBe("key-1");
    expect(sentBody(1)).toEqual({ reason: "rusak total", version: 4 });
  });

  it("keeps the conflict and the dialog open when the reload fails, and reloads on a retry", async () => {
    let contractDown = false;
    let writeOffs = 0;
    vi.mocked(apiFetch).mockImplementation(async (path: string) => {
      if (path === "/contracts/c1") {
        if (contractDown) {
          throw new ApiError("INTERNAL_ERROR", "Server sedang bermasalah.", 503);
        }
        return activeContract(writeOffs === 0 ? 3 : 4);
      }
      if (path === PATH) {
        writeOffs += 1;
        if (writeOffs === 1) {
          throw new ApiError("CONCURRENT_MODIFICATION", "Contract changed since it was read", 409);
        }
        return result();
      }
      throw new Error(`unexpected call ${path}`);
    });
    const user = userEvent.setup();
    renderWithQueryClient(<DetailHarness />);

    await openDialog(user);
    await typeReason(user, "rusak total");
    // From here every contract read fails, including the refetch that follows the refused write-off.
    contractDown = true;
    await submit(user);
    expect(await within(dialog()).findByText("Data kontrak sudah berubah")).toBeInTheDocument();

    await user.click(within(dialog()).getByRole("button", { name: "Muat ulang data" }));

    // The failed reload is reported, and nothing else changes: the dialog stays open on the conflict, which
    // still blocks a write-off with the version on screen, and the reload can be tried again.
    expect(await within(dialog()).findByText("Data kontrak gagal dimuat ulang")).toBeInTheDocument();
    expect(within(dialog()).getByText("Data kontrak sudah berubah")).toBeInTheDocument();
    expect(within(dialog()).getByLabelText("Alasan write-off")).toHaveValue("rusak total");
    const writeOff = within(dialog()).getByRole("button", { name: "Write-off sekarang" });
    expect(writeOff).toBeDisabled();
    await user.click(writeOff);
    expect(calls()).toHaveLength(1);

    contractDown = false;
    await user.click(within(dialog()).getByRole("button", { name: "Muat ulang data" }));

    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(calls()).toHaveLength(1);

    // The operator confirms again, with the reloaded version, the same reason and the same key.
    await openDialog(user);
    expect(within(dialog()).queryByText("Data kontrak gagal dimuat ulang")).not.toBeInTheDocument();
    expect(within(dialog()).queryByText("Data kontrak sudah berubah")).not.toBeInTheDocument();
    expect(within(dialog()).getByLabelText("Alasan write-off")).toHaveValue("rusak total");
    await submit(user);

    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(calls()).toHaveLength(2);
    expect(sentKey(1)).toBe("key-1");
    expect(sentBody(1)).toEqual({ reason: "rusak total", version: 4 });
  });

  it("a spent key remounts with a new key and an empty reason", async () => {
    vi.mocked(apiFetch)
      .mockRejectedValueOnce(new ApiError("IDEMPOTENCY_KEY_EXPIRED", "Kunci kedaluwarsa.", 409))
      .mockResolvedValueOnce(result() as never);
    const user = userEvent.setup();
    renderDialog();

    await openDialog(user);
    await typeReason(user, "rusak total");
    await submit(user);
    await user.click(await within(dialog()).findByRole("button", { name: "Mulai form baru" }));

    const reason = await within(dialog()).findByLabelText("Alasan write-off");
    expect(reason).toHaveValue("");
    expect(reason).toBeEnabled();
    await typeReason(user, "rusak total");
    await submit(user);
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());

    expect(sentKey(0)).toBe("key-1");
    expect(sentKey(1)).toBe("key-2");
  });
});

/** The detail page's wiring: the dialog gets the version of the contract the page has loaded. */
function DetailHarness() {
  const { data } = useContract("c1");
  if (data === undefined) {
    return null;
  }
  return (
    <WriteOffDialog
      contractId="c1"
      contractNo="MF-202611-0001"
      canStartNew={data.status === "ACTIVE"}
      version={data.version}
    />
  );
}

function activeContract(version: number): Contract {
  return { id: "c1", contract_no: "MF-202611-0001", status: "ACTIVE", version } as Contract;
}
