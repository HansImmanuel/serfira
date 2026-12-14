"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import { apiFetch } from "@/lib/api";
import type {
  ApplyCreditPayload,
  CreateContractPayload,
  Contract,
  CreditApplicationResult,
  CreditBalance,
  Installment,
  WriteOffPayload,
  WriteOffResult,
} from "@/types/contract";

const contractKey = (id: string) => ["contract", id] as const;

const fetchContract = (id: string) => apiFetch<Contract>(`/contracts/${id}`);

export function useContract(id: string) {
  return useQuery({
    queryKey: contractKey(id),
    queryFn: () => fetchContract(id),
    enabled: id.length > 0,
  });
}

/** Schedule rows exist only after activation; a DRAFT contract returns an empty list anyway. */
export function useInstallments(id: string, enabled = true) {
  return useQuery({
    queryKey: [...contractKey(id), "installments"],
    queryFn: () => apiFetch<Installment[]>(`/contracts/${id}/installments`),
    enabled: id.length > 0 && enabled,
  });
}

/** Credit is readable by `ADMIN_OPERASIONAL`/`FINANCE` only (ADR-015 matcher table). */
export function useCredit(id: string, enabled = true) {
  return useQuery({
    queryKey: [...contractKey(id), "credit"],
    queryFn: () => apiFetch<CreditBalance>(`/contracts/${id}/credit`),
    enabled: id.length > 0 && enabled,
  });
}

/**
 * Applies available customer credit to the oldest due receivable (`ADMIN_OPERASIONAL` only, ADR-015).
 * The caller owns the `Idempotency-Key` (one per logical apply operation, ADR-017): a retry after a lost
 * response replays the stored result instead of applying credit twice. The whole contract prefix — balance,
 * installments and statement — plus the contract list are invalidated once the call settles, success or
 * not: an apply whose response was lost may still have committed, and no screen may keep the old balance.
 */
export interface ApplyCreditCommand {
  payload: ApplyCreditPayload;
  idempotencyKey: string;
}

export function useApplyCredit(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ payload, idempotencyKey }: ApplyCreditCommand) =>
      apiFetch<CreditApplicationResult>(`/contracts/${id}/credit/apply`, {
        method: "POST",
        headers: { "Idempotency-Key": idempotencyKey },
        body: JSON.stringify(payload),
      }),
    onSettled: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: contractKey(id) }),
        queryClient.invalidateQueries({ queryKey: ["contracts"] }),
      ]);
    },
  });
}

export interface WriteOffCommand {
  payload: WriteOffPayload;
  idempotencyKey: string;
}

/**
 * Writes the contract off (`ADMIN_OPERASIONAL` only, ADR-015). The payload carries the version of the contract
 * on screen; a contract that changed since is 409 CONCURRENT_MODIFICATION. The caller owns the `Idempotency-Key`: a retry
 * after a lost response replays the stored result instead of failing on the already-terminated contract. The
 * contract prefix and the list are invalidated once the call settles, success or not, since a write-off whose
 * response was lost may still have committed.
 */
export function useWriteOff(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ payload, idempotencyKey }: WriteOffCommand) =>
      apiFetch<WriteOffResult>(`/contracts/${id}/write-off`, {
        method: "POST",
        headers: { "Idempotency-Key": idempotencyKey },
        body: JSON.stringify(payload),
      }),
    onSettled: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: contractKey(id) }),
        queryClient.invalidateQueries({ queryKey: ["contracts"] }),
      ]);
    },
  });
}

/**
 * Activates a DRAFT. The body carries only `version`, the contract version the operator is looking at:
 * the effective start date is the contract's `planned_start_date` (ADR-006, FE §2.4). If another operator
 * changed the draft since, the API answers 409 CONCURRENT_MODIFICATION instead of activating terms the
 * operator never saw. Activation is idempotent by state, so no `Idempotency-Key` is involved.
 */
export function useActivateContract(id: string, version: number) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: () =>
      apiFetch<Contract>(`/contracts/${id}/activate`, {
        method: "POST",
        body: JSON.stringify({ version }),
      }),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: contractKey(id) }),
        queryClient.invalidateQueries({ queryKey: [...contractKey(id), "installments"] }),
        queryClient.invalidateQueries({ queryKey: ["contracts"] }),
      ]);
    },
  });
}

/**
 * Reloads one contract and the list, so the screen shows its current terms and version. Used after a
 * 409 CONCURRENT_MODIFICATION: retrying with the version already on screen would only conflict again.
 */
export function useRefreshContract(id: string) {
  const queryClient = useQueryClient();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: contractKey(id) }),
      queryClient.invalidateQueries({ queryKey: ["contracts"] }),
    ]);
}

/**
 * Like `useRefreshContract`, but resolves only once the contract itself has been fetched again, with the
 * contract now in the cache, and rejects when that fetch fails. Invalidation alone does not report a failed
 * refetch, so a caller that must not go on with a stale version (the write-off dialog after a 409) could not
 * tell a reload that failed from one that loaded the current version. The contract's other queries
 * (installments, credit) and the list are invalidated as before; their own views report a failed refetch.
 */
export function useReloadContract(id: string) {
  const queryClient = useQueryClient();
  return async (): Promise<Contract> => {
    const key = contractKey(id);
    const [contract] = await Promise.all([
      // staleTime 0 always fetches; a fetch already in flight is joined, and its failure rejects here too.
      queryClient.fetchQuery({ queryKey: key, queryFn: () => fetchContract(id), staleTime: 0 }),
      queryClient.invalidateQueries({ queryKey: key, predicate: (query) => query.queryKey.length > key.length }),
      queryClient.invalidateQueries({ queryKey: ["contracts"] }),
    ]);
    return contract;
  };
}

export interface CreateContractCommand {
  payload: CreateContractPayload;
  idempotencyKey: string;
}

export function useCreateContract() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ payload, idempotencyKey }: CreateContractCommand) =>
      apiFetch<Contract>("/contracts", {
        method: "POST",
        headers: { "Idempotency-Key": idempotencyKey },
        body: JSON.stringify(payload),
      }),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ["contracts"] });
    },
  });
}
