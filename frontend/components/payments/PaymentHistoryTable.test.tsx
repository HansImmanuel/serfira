import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import { PaymentHistoryTable } from "@/components/payments/PaymentHistoryTable";
import { formatDateTime } from "@/lib/format";
import type { Installment } from "@/types/contract";
import type { ContractPayment } from "@/types/payment";

function installment(id: string, period_no: number): Installment {
  return {
    id,
    period_no,
    due_date: "2026-12-01",
    principal_amount: "1000000.00",
    interest_amount: "100000.00",
    recognized_interest_amount: "100000.00",
    penalty_amount: "0.00",
    paid_amount: "0.00",
    settled_amount: "0.00",
    written_off_amount: "0.00",
    status: "PENDING",
    outstanding: "1100000.00",
  };
}

const INSTALLMENTS = [installment("inst-1", 1), installment("inst-2", 2)];

const POSTED: ContractPayment = {
  id: "pay-posted",
  payment_no: "PAY-0002",
  amount: "2500000.00",
  channel: "BANK_TRANSFER",
  paid_at: "2026-11-20T10:00:00+07:00",
  status: "POSTED",
  excess_amount: "50000.00",
  voided_at: null,
  void_reason: null,
  // Deliberately scrambled: the API gives allocations in no defined order.
  allocations: [
    { installment_id: null, allocation_type: "EXCESS", amount: "50000.00" },
    { installment_id: "inst-2", allocation_type: "PRINCIPAL", amount: "800000.00" },
    { installment_id: "inst-1", allocation_type: "PRINCIPAL", amount: "1000000.00" },
    { installment_id: "inst-1", allocation_type: "INTEREST", amount: "100000.00" },
    { installment_id: "inst-2", allocation_type: "INTEREST", amount: "100000.00" },
    { installment_id: "inst-1", allocation_type: "PENALTY", amount: "5000.00" },
  ],
};

const VOIDED: ContractPayment = {
  id: "pay-voided",
  payment_no: "PAY-0001",
  amount: "1000000.00",
  channel: "CASH",
  paid_at: "2026-11-10T09:00:00+07:00",
  status: "VOIDED",
  excess_amount: "0.00",
  voided_at: "2026-11-11T08:30:00+07:00",
  void_reason: "Salah input nominal",
  allocations: [],
};

describe("PaymentHistoryTable", () => {
  it("lists payments as returned with a VOIDED badge, the void time and reason", () => {
    render(<PaymentHistoryTable payments={[POSTED, VOIDED]} installments={INSTALLMENTS} highlightId={null} />);

    const rows = screen.getAllByRole("row").slice(1);
    expect(rows.map((row) => row.id)).toEqual(["payment-pay-posted", "payment-pay-voided"]);
    const voidedRow = rows[1]!;
    expect(within(voidedRow).getByText("VOIDED")).toBeInTheDocument();
    expect(within(voidedRow).getByText(new RegExp(formatDateTime(VOIDED.voided_at!)))).toBeInTheDocument();
    expect(within(voidedRow).getByText(/Salah input nominal/)).toBeInTheDocument();
    expect(within(rows[0]!).queryByText("VOIDED")).not.toBeInTheDocument();
    expect(within(rows[0]!).getByText("POSTED")).toBeInTheDocument();
  });

  it("points aria-controls only at a rendered allocation row", async () => {
    render(<PaymentHistoryTable payments={[POSTED]} installments={INSTALLMENTS} highlightId={null} />);

    const toggle = screen.getByRole("button", { name: "Rincian" });
    expect(toggle).not.toHaveAttribute("aria-controls");
    await userEvent.click(toggle);

    const controlled = toggle.getAttribute("aria-controls");
    expect(controlled).not.toBeNull();
    expect(document.getElementById(controlled!)).toBeInTheDocument();
  });

  it("keeps each installment's allocations together while the schedule is unloaded", async () => {
    const payment: ContractPayment = {
      ...POSTED,
      allocations: [
        { installment_id: "inst-2", allocation_type: "PRINCIPAL", amount: "2200.00" },
        { installment_id: "inst-1", allocation_type: "PENALTY", amount: "1000.00" },
        { installment_id: "inst-2", allocation_type: "INTEREST", amount: "2100.00" },
        { installment_id: "inst-1", allocation_type: "INTEREST", amount: "1100.00" },
        { installment_id: null, allocation_type: "EXCESS", amount: "9900.00" },
      ],
    };
    render(<PaymentHistoryTable payments={[payment]} installments={undefined} highlightId={null} />);

    await userEvent.click(screen.getByRole("button", { name: "Rincian" }));

    const lines = screen.getAllByRole("listitem").map((item) => item.textContent ?? "");
    const order = lines.map((text) => ["2.100", "2.200", "1.000", "1.100", "9.900"].find((n) => text.includes(n)));
    expect(order).toEqual(["2.100", "2.200", "1.000", "1.100", "9.900"]);
  });

  it("highlights the linked payment row", () => {
    render(<PaymentHistoryTable payments={[POSTED, VOIDED]} installments={INSTALLMENTS} highlightId="pay-voided" />);

    const highlighted = document.querySelectorAll('[data-highlighted="true"]');
    expect(highlighted).toHaveLength(1);
    expect(highlighted[0]).toHaveAttribute("id", "payment-pay-voided");
  });

  it("keeps a highlighted VOIDED row's danger edge and label without the old amber highlight", () => {
    render(<PaymentHistoryTable payments={[VOIDED]} installments={INSTALLMENTS} highlightId={VOIDED.id} />);

    const row = screen.getByText("PAY-0001").closest("tr") as HTMLElement;
    expect(row).toHaveAttribute("data-highlighted", "true");
    expect(row).toHaveAttribute("data-tone", "danger");
    expect(within(row).getByText("VOIDED")).toBeInTheDocument();
    expect(row.className).not.toMatch(/amber/);
  });

  it("marks the parent row while its allocation lines are shown", async () => {
    const user = userEvent.setup();
    render(<PaymentHistoryTable payments={[POSTED]} installments={INSTALLMENTS} highlightId={null} />);

    const row = screen.getByText("PAY-0002").closest("tr") as HTMLElement;
    expect(row).not.toHaveAttribute("data-expanded");
    await user.click(within(row).getByRole("button", { name: "Rincian" }));
    expect(row).toHaveAttribute("data-expanded", "true");
    await user.click(within(row).getByRole("button", { name: "Rincian" }));
    expect(row).not.toHaveAttribute("data-expanded");
  });

  it("expands allocation lines in period order with EXCESS last", async () => {
    render(<PaymentHistoryTable payments={[POSTED]} installments={INSTALLMENTS} highlightId={null} />);

    const toggle = screen.getByRole("button", { name: "Rincian" });
    expect(toggle).toHaveAttribute("aria-expanded", "false");
    await userEvent.click(toggle);
    expect(toggle).toHaveAttribute("aria-expanded", "true");

    const lines = screen.getAllByRole("listitem").map((item) => item.textContent ?? "");
    const order = lines.map((text) => {
      const period = text.includes("Angsuran ke-1") ? "1" : text.includes("Angsuran ke-2") ? "2" : "X";
      const type = ["Denda", "Bunga", "Pokok", "Kelebihan"].find((label) => text.includes(label));
      return `${period}-${type}`;
    });
    expect(order).toEqual(["1-Denda", "1-Bunga", "1-Pokok", "2-Bunga", "2-Pokok", "X-Kelebihan"]);
  });

  it("shows the empty message", () => {
    render(<PaymentHistoryTable payments={[]} installments={INSTALLMENTS} highlightId={null} />);

    expect(screen.getByText("Belum ada pembayaran untuk kontrak ini.")).toBeInTheDocument();
  });

  it("offers Batalkan only on POSTED rows and only with onVoid", async () => {
    const onVoid = vi.fn();
    const user = userEvent.setup();
    const { rerender } = render(
      <PaymentHistoryTable payments={[POSTED, VOIDED]} installments={INSTALLMENTS} highlightId={null} />,
    );
    expect(screen.queryByRole("button", { name: /^Batalkan/ })).not.toBeInTheDocument();

    rerender(
      <PaymentHistoryTable payments={[POSTED, VOIDED]} installments={INSTALLMENTS} highlightId={null} onVoid={onVoid} />,
    );
    const rows = screen.getAllByRole("row").slice(1);
    expect(within(rows[1]!).queryByRole("button", { name: /^Batalkan/ })).not.toBeInTheDocument();
    await user.click(within(rows[0]!).getByRole("button", { name: "Batalkan PAY-0002" }));

    expect(onVoid).toHaveBeenCalledWith(POSTED);
  });
});
