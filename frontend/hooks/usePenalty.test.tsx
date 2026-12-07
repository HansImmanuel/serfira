import { QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook } from "@testing-library/react";
import type { ReactNode } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("@/lib/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@/lib/api")>();
  return { ...actual, apiFetch: vi.fn() };
});

import { useAdjustPenalty } from "@/hooks/usePenalty";
import { ApiError, apiFetch } from "@/lib/api";
import type { PenaltyAdjustmentPayload, PenaltyAdjustmentResult } from "@/types/penalty";

import { createTestQueryClient } from "../test/utils";

const PAYLOAD: PenaltyAdjustmentPayload = {
  contract_id: "c1",
  installment_id: "i1",
  adjustment_type: "REDUCE",
  amount: "1000.00",
  reason: "keringanan",
};

const RESULT: PenaltyAdjustmentResult = {
  id: "a1",
  installment_id: "i1",
  adjustment_type: "REDUCE",
  amount: "1000.00",
  reason: "keringanan",
  approved_by: "u1",
  created_at: "2026-12-06T10:00:00+07:00",
  effective_penalty: "2146.66",
};

const SEEDED_KEYS = [
  ["contract", "c1"],
  ["contract", "c1", "installments"],
  ["contract", "c1", "statement", 0, { refType: null, from: null, to: null }],
  ["contracts", { page: 0 }],
] as const;

function setup() {
  const queryClient = createTestQueryClient();
  for (const key of SEEDED_KEYS) {
    queryClient.setQueryData(key, { seeded: true });
  }
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
  );
  const hook = renderHook(() => useAdjustPenalty("c1"), { wrapper });
  return { queryClient, hook };
}

describe("useAdjustPenalty", () => {
  beforeEach(() => {
    vi.mocked(apiFetch).mockReset();
  });

  it("adjusts with the key header and the full payload body", async () => {
    vi.mocked(apiFetch).mockResolvedValue(RESULT);
    const { hook } = setup();

    await act(() => hook.result.current.mutateAsync({ payload: PAYLOAD, idempotencyKey: "k" }));

    expect(apiFetch).toHaveBeenCalledWith("/penalty-adjustments", {
      method: "POST",
      headers: { "Idempotency-Key": "k" },
      body: JSON.stringify(PAYLOAD),
    });
  });

  it("invalidates the contract prefix and the list after a failed adjustment", async () => {
    vi.mocked(apiFetch).mockRejectedValue(new TypeError("Failed to fetch"));
    const { hook, queryClient } = setup();

    await act(async () => {
      await expect(hook.result.current.mutateAsync({ payload: PAYLOAD, idempotencyKey: "k" })).rejects.toThrow();
    });

    for (const key of SEEDED_KEYS) {
      expect(queryClient.getQueryState(key)?.isInvalidated, JSON.stringify(key)).toBe(true);
    }
  });

  it("treats a success without data as an unknown outcome, so the adjustment is retried with the same key", async () => {
    vi.mocked(apiFetch).mockResolvedValue(null as never);
    const { hook } = setup();

    let thrown: unknown;
    await act(async () => {
      thrown = await hook.result.current
        .mutateAsync({ payload: PAYLOAD, idempotencyKey: "k" })
        .catch((error: unknown) => error);
    });

    expect(thrown).toBeInstanceOf(ApiError);
    expect((thrown as ApiError).status).toBeGreaterThanOrEqual(500);
  });
});
