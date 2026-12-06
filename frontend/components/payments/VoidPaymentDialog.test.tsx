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

import { VoidPaymentDialog } from "@/components/payments/VoidPaymentDialog";
import type { OperationDialogHandle } from "@/components/shared/operationHandle";
import { ApiError, apiFetch } from "@/lib/api";
import { newIdempotencyKey } from "@/lib/idempotency";
import type { ContractPayment, Payment } from "@/types/payment";

import { renderWithQueryClient } from "../../test/utils";

function contractPayment(id: string, paymentNo: string): ContractPayment {
  return {
    id,
    payment_no: paymentNo,
    amount: "2500000.00",
    channel: "BANK_TRANSFER",
    paid_at: "2026-11-20T10:00:00+07:00",
    status: "POSTED",
    excess_amount: "0.00",
    voided_at: null,
    void_reason: null,
    allocations: [],
  };
}

const FIRST = contractPayment("p1", "PAY-0002");
const OTHER = contractPayment("p2", "PAY-0003");

const VOIDED: Payment = {
  id: "p1",
  payment_no: "PAY-0002",
  contract_id: "c1",
  amount: "2500000.00",
  channel: "BANK_TRANSFER",
  paid_at: "2026-11-20T10:00:00+07:00",
  status: "VOIDED",
  excess_amount: "0.00",
  allocations: [],
};

function calls() {
  return vi.mocked(apiFetch).mock.calls.filter(([path]) => String(path).endsWith("/void"));
}

function sent(index: number) {
  const [path, init] = calls()[index] ?? [];
  return { path, key: init?.headers?.["Idempotency-Key"], body: init?.body };
}

function dialog() {
  return screen.getByRole("dialog");
}

function renderDialog(canStartNew = true, returnFocusFallback?: () => HTMLElement | null) {
  const ref = createRef<OperationDialogHandle<ContractPayment>>();
  renderWithQueryClient(
    <VoidPaymentDialog
      ref={ref}
      contractId="c1"
      canStartNew={canStartNew}
      returnFocusFallback={returnFocusFallback}
    />,
  );
  return ref;
}

/** A focusable element outside React, standing in for a row's "Batalkan" button. */
function outsideButton(label: string) {
  const button = document.createElement("button");
  button.textContent = label;
  document.body.append(button);
  return button;
}

async function openFor(ref: React.RefObject<OperationDialogHandle<ContractPayment> | null>, payment: ContractPayment) {
  act(() => ref.current?.open(payment));
  return screen.findByRole("dialog");
}

async function typeReason(user: ReturnType<typeof userEvent.setup>, text: string) {
  await user.type(within(dialog()).getByLabelText("Alasan pembatalan"), text);
}

async function submit(user: ReturnType<typeof userEvent.setup>) {
  await user.click(within(dialog()).getByRole("button", { name: "Batalkan pembayaran" }));
}

async function close(user: ReturnType<typeof userEvent.setup>) {
  await user.click(within(dialog()).getByRole("button", { name: "Tutup" }));
  await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
}

describe("VoidPaymentDialog", () => {
  beforeEach(() => {
    vi.mocked(apiFetch).mockReset();
    vi.mocked(toast.success).mockClear();
    let issued = 0;
    vi.mocked(newIdempotencyKey).mockImplementation(() => `key-${++issued}`);
  });

  it("voids the payment with the trimmed reason and one key", async () => {
    vi.mocked(apiFetch).mockResolvedValue(VOIDED as never);
    const user = userEvent.setup();
    const ref = renderDialog();

    await openFor(ref, FIRST);
    expect(dialog()).toHaveTextContent("PAY-0002");
    expect(dialog()).toHaveTextContent("Pembayaran dibatalkan dan alokasinya dibalik. Tindakan ini tidak dapat dibatalkan.");
    await typeReason(user, "  salah input  ");
    expect(dialog()).toHaveTextContent("11/500");
    await submit(user);

    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(calls()).toHaveLength(1);
    expect(apiFetch).toHaveBeenCalledWith("/payments/p1/void", {
      method: "POST",
      headers: { "Idempotency-Key": "key-1" },
      body: '{"reason":"salah input"}',
    });
    expect(toast.success).toHaveBeenCalledWith("Pembayaran PAY-0002 dibatalkan.");
  });

  it("requires a reason", async () => {
    const user = userEvent.setup();
    const ref = renderDialog();

    await openFor(ref, FIRST);
    await typeReason(user, "   ");
    expect(dialog()).toHaveTextContent("0/500");
    await submit(user);

    expect(within(dialog()).getByRole("alert")).toHaveTextContent("Alasan wajib diisi.");
    expect(calls()).toHaveLength(0);
  });

  it("keeps the payment, key and reason after a lost response, even when another row asks to open", async () => {
    vi.mocked(apiFetch)
      .mockRejectedValueOnce(new ApiError("SERVICE_UNAVAILABLE", "Layanan tidak tersedia", 503))
      .mockResolvedValueOnce(VOIDED as never);
    const user = userEvent.setup();
    const ref = renderDialog();

    await openFor(ref, FIRST);
    await typeReason(user, "salah input");
    await submit(user);
    await within(dialog()).findByRole("button", { name: "Coba lagi" });
    await close(user);

    await openFor(ref, OTHER);
    expect(dialog()).toHaveTextContent("PAY-0002");
    expect(dialog()).not.toHaveTextContent("PAY-0003");
    expect(within(dialog()).getByLabelText("Alasan pembatalan")).toBeDisabled();
    await user.click(within(dialog()).getByRole("button", { name: "Coba lagi" }));

    await waitFor(() => expect(calls()).toHaveLength(2));
    expect(sent(1)).toEqual({ path: "/payments/p1/void", key: "key-1", body: '{"reason":"salah input"}' });
  });

  it("a spent key shows SpentKeyAlert and only Mulai form baru starts over", async () => {
    vi.mocked(apiFetch)
      .mockRejectedValueOnce(new ApiError("CONFLICT", "Idempotency-Key already used", 409))
      .mockRejectedValueOnce(new ApiError("PAYMENT_NOT_VOIDABLE", "Pembayaran sudah dibatalkan", 409));
    const user = userEvent.setup();
    const ref = renderDialog();

    await openFor(ref, FIRST);
    await typeReason(user, "salah input");
    await submit(user);
    expect(await within(dialog()).findByText("Pembatalan tidak dicatat")).toBeInTheDocument();
    expect(within(dialog()).getByRole("button", { name: "Batalkan pembayaran" })).toBeDisabled();
    await close(user);

    await openFor(ref, OTHER);
    expect(dialog()).toHaveTextContent("PAY-0002");
    expect(within(dialog()).getByText("Pembatalan tidak dicatat")).toBeInTheDocument();

    await user.click(within(dialog()).getByRole("button", { name: "Mulai form baru" }));
    await typeReason(user, "salah input");
    await submit(user);

    await waitFor(() => expect(calls()).toHaveLength(2));
    expect(sent(1).key).toBe("key-2");
  });

  it.each([
    [
      "PAYMENT_CREDIT_CONSUMED",
      "Kredit dari kelebihan bayar ini sudah dipakai, sehingga pembayaran tidak dapat dibatalkan.",
    ],
    ["PAYMENT_NOT_VOIDABLE", "Angsuran pembayaran ini sudah SETTLED"],
  ])("%s is definite: the message shows, the reason stays editable, and a new target opens", async (code, message) => {
    vi.mocked(apiFetch).mockRejectedValueOnce(new ApiError(code, "Angsuran pembayaran ini sudah SETTLED", 409));
    const user = userEvent.setup();
    const ref = renderDialog();

    await openFor(ref, FIRST);
    await typeReason(user, "salah input");
    await submit(user);

    expect(await within(dialog()).findByText(new RegExp(message))).toBeInTheDocument();
    expect(within(dialog()).getByLabelText("Alasan pembatalan")).toBeEnabled();
    await close(user);

    await openFor(ref, OTHER);
    expect(dialog()).toHaveTextContent("PAY-0003");
    expect(dialog()).not.toHaveTextContent(message);
  });

  it("returns focus to the row button that opened it", async () => {
    const user = userEvent.setup();
    const ref = renderDialog();
    const opener = outsideButton("Batalkan PAY-0002");
    opener.focus();

    await openFor(ref, FIRST);
    await close(user);

    await waitFor(() => expect(opener).toHaveFocus());
    opener.remove();
  });

  it("falls back when the opener is gone, as after a successful void", async () => {
    vi.mocked(apiFetch).mockResolvedValue(VOIDED as never);
    const user = userEvent.setup();
    const fallback = outsideButton("Pembayaran");
    const ref = renderDialog(true, () => fallback);
    const opener = outsideButton("Batalkan PAY-0002");
    opener.focus();

    await openFor(ref, FIRST);
    await typeReason(user, "salah input");
    opener.remove();
    await submit(user);

    await waitFor(() => expect(fallback).toHaveFocus());
    fallback.remove();
  });
});
