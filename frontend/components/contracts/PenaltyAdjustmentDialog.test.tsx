import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { createRef } from "react";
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

import { PenaltyAdjustmentDialog, validatePenaltyAmount } from "@/components/contracts/PenaltyAdjustmentDialog";
import type { OperationDialogHandle } from "@/components/shared/operationHandle";
import { ApiError, apiFetch } from "@/lib/api";
import { formatMoney } from "@/lib/format";
import { newIdempotencyKey } from "@/lib/idempotency";
import type { Installment } from "@/types/contract";
import type { PenaltyAdjustmentResult } from "@/types/penalty";

import { renderWithQueryClient } from "../../test/utils";

function installment(id: string, periodNo: number, penalty: string): Installment {
  return {
    id,
    period_no: periodNo,
    due_date: "2026-12-01",
    principal_amount: "1000000.00",
    interest_amount: "150000.00",
    recognized_interest_amount: "150000.00",
    penalty_amount: penalty,
    paid_amount: "0.00",
    settled_amount: "0.00",
    written_off_amount: "0.00",
    status: "OVERDUE",
    outstanding: "1150000.00",
  };
}

const SECOND = installment("i2", 2, "3146.66");
const THIRD = installment("i3", 3, "500.00");

function result(type: "WAIVE" | "REDUCE", amount: string, effective: string): PenaltyAdjustmentResult {
  return {
    id: "a1",
    installment_id: "i2",
    adjustment_type: type,
    amount,
    reason: "keringanan",
    approved_by: "u1",
    created_at: "2026-12-06T10:00:00+07:00",
    effective_penalty: effective,
  };
}

function calls() {
  return vi.mocked(apiFetch).mock.calls.filter(([path]) => path === "/penalty-adjustments");
}

function sent(index: number) {
  const init = calls()[index]?.[1];
  return { key: init?.headers?.["Idempotency-Key"], body: JSON.parse(String(init?.body)) as unknown };
}

function dialog() {
  return screen.getByRole("dialog");
}

function renderDialog() {
  const ref = createRef<OperationDialogHandle<Installment>>();
  renderWithQueryClient(<PenaltyAdjustmentDialog ref={ref} contractId="c1" canStartNew />);
  return ref;
}

async function openFor(ref: React.RefObject<OperationDialogHandle<Installment> | null>, target: Installment) {
  act(() => ref.current?.open(target));
  return screen.findByRole("dialog");
}

async function typeReason(user: ReturnType<typeof userEvent.setup>, text: string) {
  await user.type(within(dialog()).getByLabelText("Alasan penyesuaian"), text);
}

async function chooseReduce(user: ReturnType<typeof userEvent.setup>, amount: string) {
  await user.click(within(dialog()).getByRole("radio", { name: "Kurangi denda" }));
  const input = within(dialog()).getByLabelText("Jumlah");
  await user.clear(input);
  await user.type(input, amount);
}

async function submit(user: ReturnType<typeof userEvent.setup>) {
  await user.click(within(dialog()).getByRole("button", { name: "Simpan" }));
}

async function close(user: ReturnType<typeof userEvent.setup>) {
  await user.click(within(dialog()).getByRole("button", { name: "Tutup" }));
  await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
}

describe("validatePenaltyAmount", () => {
  it("waives exactly the remaining penalty", () => {
    expect(validatePenaltyAmount("WAIVE", "", "3146.66")).toEqual({ amount: "3146.66" });
  });

  it.each(["0", "-1", "1.234", "abc", "3146.67"])("rejects a reduction of %s", (input) => {
    expect(validatePenaltyAmount("REDUCE", input, "3146.66")).toHaveProperty("error");
  });

  it("names the remaining penalty when the reduction is above it", () => {
    expect(validatePenaltyAmount("REDUCE", "3146.67", "3146.66")).toEqual({
      error: "Melebihi sisa denda (maksimal 3146.66).",
    });
  });

  it("accepts a reduction equal to the remaining penalty, normalized to scale 2", () => {
    expect(validatePenaltyAmount("REDUCE", "3146.66", "3146.66")).toEqual({ amount: "3146.66" });
    expect(validatePenaltyAmount("REDUCE", "1000", "3146.66")).toEqual({ amount: "1000.00" });
  });
});

describe("PenaltyAdjustmentDialog", () => {
  beforeEach(() => {
    vi.mocked(apiFetch).mockReset();
    vi.mocked(toast.success).mockClear();
    let issued = 0;
    vi.mocked(newIdempotencyKey).mockImplementation(() => `key-${++issued}`);
  });

  it("waives the whole remaining penalty", async () => {
    vi.mocked(apiFetch).mockResolvedValue(result("WAIVE", "3146.66", "0.00") as never);
    const user = userEvent.setup();
    const ref = renderDialog();

    await openFor(ref, SECOND);
    expect(dialog()).toHaveTextContent("Denda angsuran ke-2");
    expect(within(dialog()).getByLabelText("Jumlah")).toHaveAttribute("readonly");
    expect(within(dialog()).getByLabelText("Jumlah")).toHaveValue("3146.66");
    await typeReason(user, "  keringanan  ");
    await submit(user);

    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(calls()).toHaveLength(1);
    expect(sent(0)).toEqual({
      key: "key-1",
      body: {
        contract_id: "c1",
        installment_id: "i2",
        adjustment_type: "WAIVE",
        amount: "3146.66",
        reason: "keringanan",
      },
    });
    expect(toast.success).toHaveBeenCalledWith(`Sisa denda angsuran ke-2 kini ${formatMoney("0.00")}.`);
  });

  it("reduces by the typed amount", async () => {
    vi.mocked(apiFetch).mockResolvedValue(result("REDUCE", "1000.00", "2146.66") as never);
    const user = userEvent.setup();
    const ref = renderDialog();

    await openFor(ref, SECOND);
    await chooseReduce(user, "1000");
    await typeReason(user, "keringanan");
    await submit(user);

    await waitFor(() => expect(calls()).toHaveLength(1));
    expect(sent(0).body).toMatchObject({ adjustment_type: "REDUCE", amount: "1000.00" });
    await waitFor(() =>
      expect(toast.success).toHaveBeenCalledWith(`Sisa denda angsuran ke-2 kini ${formatMoney("2146.66")}.`),
    );
  });

  it("checks the amount before sending anything", async () => {
    const user = userEvent.setup();
    const ref = renderDialog();

    await openFor(ref, SECOND);
    await chooseReduce(user, "3146.67");
    await typeReason(user, "keringanan");
    await submit(user);

    expect(within(dialog()).getByRole("alert")).toHaveTextContent("Melebihi sisa denda (maksimal 3146.66).");
    expect(calls()).toHaveLength(0);
  });

  it("PENALTY_EXCEEDS_EFFECTIVE keeps the key and lets the amount be corrected", async () => {
    vi.mocked(apiFetch)
      .mockRejectedValueOnce(new ApiError("PENALTY_EXCEEDS_EFFECTIVE", "amount exceeds the remaining penalty", 409))
      .mockResolvedValueOnce(result("REDUCE", "500.00", "146.66") as never);
    const user = userEvent.setup();
    const ref = renderDialog();

    await openFor(ref, SECOND);
    await chooseReduce(user, "3000");
    await typeReason(user, "keringanan");
    await submit(user);

    expect(await within(dialog()).findByText("Jumlah melebihi sisa denda angsuran ini.")).toBeInTheDocument();
    const amount = within(dialog()).getByLabelText("Jumlah");
    expect(amount).toBeEnabled();
    await user.clear(amount);
    await user.type(amount, "500");
    await submit(user);

    await waitFor(() => expect(calls()).toHaveLength(2));
    expect(sent(1).key).toBe("key-1");
    expect(sent(1).body).toMatchObject({ adjustment_type: "REDUCE", amount: "500.00" });
  });

  it("keeps installment, key and body after a lost response when another row asks to open", async () => {
    vi.mocked(apiFetch)
      .mockRejectedValueOnce(new TypeError("Failed to fetch"))
      .mockResolvedValueOnce(result("REDUCE", "1000.00", "2146.66") as never);
    const user = userEvent.setup();
    const ref = renderDialog();

    await openFor(ref, SECOND);
    await chooseReduce(user, "1000");
    await typeReason(user, "keringanan");
    await submit(user);
    await within(dialog()).findByRole("button", { name: "Coba lagi" });
    await close(user);

    await openFor(ref, THIRD);
    expect(dialog()).toHaveTextContent("Denda angsuran ke-2");
    expect(within(dialog()).getByLabelText("Jumlah")).toBeDisabled();
    expect(within(dialog()).getByLabelText("Alasan penyesuaian")).toBeDisabled();
    await user.click(within(dialog()).getByRole("button", { name: "Coba lagi" }));

    await waitFor(() => expect(calls()).toHaveLength(2));
    expect(sent(1)).toEqual(sent(0));
    expect(sent(1).key).toBe("key-1");
  });

  it("a spent key shows SpentKeyAlert", async () => {
    vi.mocked(apiFetch).mockRejectedValueOnce(new ApiError("IDEMPOTENCY_KEY_EXPIRED", "key expired", 409));
    const user = userEvent.setup();
    const ref = renderDialog();

    await openFor(ref, SECOND);
    await typeReason(user, "keringanan");
    await submit(user);

    expect(await within(dialog()).findByText("Penyesuaian denda tidak dicatat")).toBeInTheDocument();
    expect(within(dialog()).getByRole("button", { name: "Simpan" })).toBeDisabled();
    await close(user);
    await openFor(ref, THIRD);
    expect(dialog()).toHaveTextContent("Denda angsuran ke-2");

    vi.mocked(apiFetch).mockResolvedValueOnce(result("WAIVE", "3146.66", "0.00") as never);
    await user.click(within(dialog()).getByRole("button", { name: "Mulai form baru" }));
    await typeReason(user, "keringanan");
    await submit(user);

    await waitFor(() => expect(calls()).toHaveLength(2));
    expect(sent(1).key).toBe("key-2");
  });

  it("returns focus to the Denda button that opened it", async () => {
    const user = userEvent.setup();
    const ref = renderDialog();
    const opener = document.createElement("button");
    opener.textContent = "Denda angsuran ke-2";
    document.body.append(opener);
    opener.focus();

    await openFor(ref, SECOND);
    await close(user);

    await waitFor(() => expect(opener).toHaveFocus());
    opener.remove();
  });
});
