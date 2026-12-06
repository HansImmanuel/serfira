# T40 — Payment Void and Penalty Waive/Reduce Screens Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `POST /penalty-adjustments` becomes retry-safe under an `Idempotency-Key`, and the contract detail screen
gets a payment-void dialog and a penalty waive/reduce dialog.

**Architecture:**
- **Backend.** The penalty adjustment runs inside `IdempotencyService.execute`, the same way as write-off. A
  V29 `idempotency_key` column with a partial unique index on `penalty_adjustment` keeps a key spent after the
  T18 cleanup job deletes its claim row. This is the payment/settlement pattern, because an adjustment creates
  its own row; void needed a side table (T31) only because it creates none. The over-waive answer gets its own
  code, so `CONFLICT` on this endpoint only ever means a reused key.
- **Frontend.** Both dialogs mount in `ContractDetailView` beside settlement and write-off, outside the Tabs,
  because Radix unmounts inactive tab content and a lost-response key must survive a tab switch. Table rows open
  them through an imperative handle.

**Tech Stack:** Spring Boot 4 / Java / PostgreSQL / Flyway (backend); Next.js 16.4.6, React, TypeScript, TanStack
Query v5, shadcn/ui, Vitest + Testing Library (frontend).

**Spec:** `docs/tasks.md` → Sprint 10 → T40 (its 2026-12-06 decisions); `docs/06_FRONTEND_SPEC.md` §2.11 and
§2.12 (written with this plan); ADR-017, ADR-019, ADR-020.

## Global Constraints

- **Reasons.** The void reason is required in the UI (trimmed, at most 500), while the API keeps it optional.
  The penalty reason is required and at most 500 in both API (`@Size(max = 500)`) and UI. Each counter shows
  the trimmed length, as T42 did for write-off.
- **Keys.** One `Idempotency-Key` per operation. It survives closing and reopening the dialog, and a new key
  comes only after success or "Mulai form baru". A spent key never resubmits, and an unknown outcome only
  retries with the same key and body (`isOutcomeUnknown`, `SpentKeyAlert` from T42).
- **New code.** `PENALTY_EXCEEDS_EFFECTIVE` (409) replaces `CONFLICT` for over-waive; it rolls the claim back,
  so the key stays usable.
- **Endpoint scope string:** `"POST /api/v1/penalty-adjustments"`.
- **Money** is exact decimal strings (ADR-024): `normalizeMoney` / `compareMoney`, never `Number`.
- UI copy is Indonesian and badges keep domain terms (T42 decision). Commits carry no attribution trailer.
- **Gates:** backend `./gradlew check` (from `backend/`); frontend `npm test`, `npm run lint`,
  `npm run typecheck`, and `NEXT_PUBLIC_API_BASE_URL=https://ci-build.invalid npm run build`.

## Review Focus

1. **Lost response on a REDUCE.** A retry with the same key and body replays the first adjustment; the penalty
   drops once. Task 1 pins it.
2. **The same key after the claim row is gone (T18 cleanup).** The answer is 409 `IDEMPOTENCY_KEY_EXPIRED`, never
   a second adjustment. Task 1 pins it.
3. **Switching tabs while a void's outcome is unknown.** On return, "Batalkan" reopens the same payment with the
   same key and a locked reason. Task 4 pins it.
4. **"Batalkan" on a second payment while the first void's key is spent.** The spent-key alert for the first
   payment shows; no new void starts until "Mulai form baru". Task 4 pins it.
5. **REDUCE amount equal to the remaining penalty, or above it.** Equal is accepted; above is a field error with
   no request sent; the server's `PENALTY_EXCEEDS_EFFECTIVE` (penalty paid meanwhile) leaves the amount editable
   under the same key. Task 5 pins it.

---

### Task 1: Keyed penalty adjustment (backend)

**Files:**
- Create: `backend/src/main/resources/db/migration/V29__penalty_adjustment_idempotency.sql`,
  `backend/src/main/java/com/serfira/shared/error/PenaltyExceedsEffectiveException.java`
- Modify:
  - `backend/src/main/java/com/serfira/shared/error/ErrorCode.java` (add `PENALTY_EXCEEDS_EFFECTIVE`)
  - `penalty/domain/PenaltyAdjustment.java` (an `idempotencyKey` column, set at construction)
  - `penalty/application/PenaltyAdjustmentService.java`
  - `penalty/application/PenaltyAdjustmentRetryingService.java`
  - `penalty/api/PenaltyAdjustmentController.java` (header and OpenAPI responses)
  - `penalty/api/PenaltyAdjustmentRequest.java` (`@Size(max = 500)` on `reason`)
- Test: `backend/src/test/java/com/serfira/penalty/PenaltyAdjustmentIT.java`; send a key from the existing
  callers `PenaltyAdjustmentConcurrencyIT`, `CreditFundedResolutionIT`, `EffectivePenaltyReadConsistencyIT`,
  `OutstandingReportIT` and `EndpointRoleMatrixIT`.

**Interfaces:**
- Produces:
  - **HTTP:** `POST /api/v1/penalty-adjustments` requires `Idempotency-Key` (missing → 400 `VALIDATION_ERROR`),
    with the response body unchanged.
  - **Errors:** 409 `PENALTY_EXCEEDS_EFFECTIVE` for over-waive, 409 `CONFLICT` for a reused key with a
    different body, and 409 `IDEMPOTENCY_KEY_EXPIRED` for a spent key.
  - **Service:** `PenaltyAdjustmentRetryingService.adjust(UUID contractId, UUID installmentId,
    PenaltyAdjustmentType type, BigDecimal amount, String reason, String idempotencyKey)`.

- [ ] **Step 1: Write the failing tests** in `PenaltyAdjustmentIT`. The `adjust(...)` helper gains a key
  argument; existing tests pass a fresh UUID each.
  - **`anIdenticalRetryReplaysTheFirstAdjustment`:** a REDUCE of 1000.00 twice with key `k1`. Both 200 with the
    same `id`, one `penalty_adjustment` row, one `PENALTY_WAIVER` journal entry, effective penalty down by
    1000.00 once.
  - **`theSameKeyWithADifferentBodyIsAConflict`:** `k2` with 1000.00, then `k2` with 500.00. The second is 409
    `CONFLICT`, with one row.
  - **`aMissingKeyIsRejected`:** no header gives 400 `VALIDATION_ERROR` and no row.
  - **`anOverWaiverAnswersPenaltyExceedsEffectiveAndLeavesTheKeyUsable`:** rename the existing over-waive test.
    Over-waive with `k3` is 409 `PENALTY_EXCEEDS_EFFECTIVE`; then `k3` with a valid amount is 200.
  - **`aKeyWhoseClaimWasCleanedUpIsExpiredNotReapplied`:** `k4` succeeds; delete its `idempotency_keys` row; the
    same `k4` and body is 409 `IDEMPOTENCY_KEY_EXPIRED`, with one row.
  - **`anOverLongReasonIsRejected`:** a 501-character reason gives 400 and no row.
- [ ] **Step 2: Run** `./gradlew test --tests com.serfira.penalty.PenaltyAdjustmentIT` from `backend/`.
  Expected: the new tests FAIL (no key handling, `CONFLICT` code).
- [ ] **Step 3: Implement.**
  - **V29:** `ALTER TABLE penalty_adjustment ADD COLUMN idempotency_key VARCHAR(80) NULL;` plus
    `CREATE UNIQUE INDEX uq_penalty_adjustment_idempotency ON penalty_adjustment (idempotency_key) WHERE
    idempotency_key IS NOT NULL;`. Existing rows stay `NULL`, and a header comment says why. The V1
    append-only trigger blocks only row UPDATE/DELETE, not DDL.
  - **Service:** mirror `ContractWriteOffCommandService.writeOff`. Trim the key, then
    `idempotency.execute(ENDPOINT, key, canonicalize(...), PenaltyAdjustmentResult.class, () -> apply(...))`.
    Canonical fields are `contract_id`, `installment_id`, `adjustment_type`, `amount` (normalized scale 2) and
    `reason`, built with `CanonicalRequestJson`.
  - **Errors:** a `DataIntegrityViolationException` naming `uq_penalty_adjustment_idempotency` becomes
    `IdempotencyKeyExpiredException`, as `PaymentApplicationService.translatePaymentViolation` does. Over-waive
    throws `PenaltyExceedsEffectiveException`, modelled on `CreditExceedsBalanceException`, with its Javadoc on
    why it is not `CONFLICT`.
  - **Callers:** the retrying service passes the key through, and the controller reads
    `@RequestHeader(value = "Idempotency-Key", required = false)`.
- [ ] **Step 4: Update the five callers** to send a key (a fresh UUID per request), then run
  `./gradlew test --tests 'com.serfira.penalty.*' --tests com.serfira.contract.CreditFundedResolutionIT --tests
  com.serfira.contract.EffectivePenaltyReadConsistencyIT --tests com.serfira.reporting.OutstandingReportIT
  --tests com.serfira.shared.security.EndpointRoleMatrixIT`. Expected: PASS.
- [ ] **Step 5: Documentation.**
  - **ADR-019:** add `## Addendum (2026-12-06, T40) — the adjustment is keyed`, covering the key, the V29
    backstop and why it is a column, not a side table, plus the new code.
  - **README:** the API row reads "Waive or reduce accrued penalty (`Idempotency-Key` required)".
  - **TS:** append "dengan `Idempotency-Key` (T40)" to the `02_TECH_SPEC.md:439` line.
- [ ] **Step 6: Run** `./gradlew check` from `backend/`. Expected: BUILD SUCCESSFUL. Note the suite and test
  counts.
- [ ] **Step 7: Commit** `feat(t40): key the penalty adjustment and give over-waive its own code`.

### Task 2: Frontend types and hooks for both writes

**Files:**
- Create: `frontend/types/penalty.ts`, `frontend/hooks/usePenalty.ts`, `frontend/hooks/usePenalty.test.tsx`
- Modify: `frontend/types/payment.ts`, `frontend/hooks/usePayment.ts`, `frontend/hooks/usePayment.test.tsx`

**Interfaces:**
- Produces:
  - `type VoidPaymentPayload = { reason: string }`.
  - `type PenaltyAdjustmentType = "WAIVE" | "REDUCE"`.
  - `PenaltyAdjustmentPayload`: `{ contract_id; installment_id; adjustment_type; amount: Money; reason }`.
  - `PenaltyAdjustmentResult`: `{ id; installment_id; adjustment_type; amount: Money; reason; approved_by;
    created_at; effective_penalty: Money }`.
  - `useVoidPayment(contractId): UseMutationResult<Payment, Error, { paymentId: string; payload:
    VoidPaymentPayload; idempotencyKey: string }>`.
  - `useAdjustPenalty(contractId): UseMutationResult<PenaltyAdjustmentResult, Error, { payload:
    PenaltyAdjustmentPayload; idempotencyKey: string }>`.
  - Both invalidate `["contract", contractId]` and `["contracts"]` in `onSettled` (success or not), like
    `useWriteOff`.

- [ ] **Step 1: Write the failing tests.**
  - **`usePayment.test.tsx`, `"voids with the key header and the reason body"`:** `apiFetch` is called with
    `/payments/p1/void`, `{ method: "POST", headers: { "Idempotency-Key": "k" }, body: '{"reason":"salah
    input"}' }`.
  - **`"invalidates the contract prefix and the list after a failed void"`:** reject the call, then expect
    `invalidateQueries` on both keys.
  - **`usePenalty.test.tsx`:** the same two tests for `/penalty-adjustments` with the full payload body.
- [ ] **Step 2: Run** `npx vitest run hooks/usePayment.test.tsx hooks/usePenalty.test.tsx`. Expected: FAIL.
- [ ] **Step 3: Implement** the types and hooks following `useWriteOff`.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(t40): void and penalty-adjustment hooks`.

### Task 3: A dialog that one row at a time can open

**Files:**
- Create: `frontend/components/shared/operationHandle.ts`

**Interfaces:**
- Produces: `interface OperationDialogHandle<T> { open(target: T): void }`. Tasks 4 and 5 expose it through
  React 19's `ref` prop. Each dialog's target rule: `open(target)` replaces the target only while the operation
  is not unresolved (no unknown outcome, no spent key, nothing pending). Otherwise it just reopens the
  unresolved operation on its own target.

This is a type only, with no test of its own; Tasks 4 and 5 test the rule. Fold it into Task 4's commit.

### Task 4: Void payment dialog and the "Batalkan" action

**Files:**
- Create: `frontend/components/payments/VoidPaymentDialog.tsx`,
  `frontend/components/payments/VoidPaymentDialog.test.tsx`
- Modify:
  - `frontend/components/payments/PaymentHistoryTable.tsx` (an optional `onVoid?: (payment: ContractPayment) =>
    void`; when given, a "Batalkan" button on POSTED rows)
  - `frontend/components/payments/ContractPaymentsPanel.tsx` (passes `onVoid` through)
  - `frontend/components/contracts/ContractDetailView.tsx` (mounts the dialog and passes `onVoid` only for
    `canWrite`)
  - `frontend/components/payments/PaymentHistoryTable.test.tsx`

**Interfaces:**
- Consumes: `useVoidPayment` (Task 2), `OperationDialogHandle` (Task 3), `SpentKeyAlert`, `isOutcomeUnknown`,
  `isSpentKeyError`, `useIdempotencyKey`.
- Produces: `VoidPaymentDialog({ contractId, canStartNew, ref }: { contractId: string; canStartNew: boolean;
  ref: Ref<OperationDialogHandle<ContractPayment>> })`. `canStartNew` is
  `status === "ACTIVE" || (status === "CLOSED" && closed_reason === "MATURITY")`.
- Structure: mirror `WriteOffDialog`. An outer component holds `{ id, target, initiallyOpen }` and remounts the
  inner `VoidPaymentOperation` by `id` after success or "Mulai form baru". The inner one owns the key, the
  reason, `sentWhileUnknown` and `open`, and exposes `open(target)` per Task 3's rule.
- Copy and error table: FE spec §2.11 verbatim. Reason validation reuses `validateWriteOffReason`'s rule; extract
  it as `validateReason(input)` in `lib/reason.ts` and point `WriteOffDialog` at it.

- [ ] **Step 1: Write the failing tests** in `VoidPaymentDialog.test.tsx`. They render a harness that calls
  `ref.current.open(payment)`.
  - **`"voids the payment with the trimmed reason and one key"`:** `/payments/p1/void`, header `key-1`, body
    `{"reason":"salah input"}`; the toast names `PAY-0002`; the dialog closes.
  - **`"requires a reason"`:** spaces only gives "Alasan wajib diisi.", no call, and a counter of `0/500`.
  - **`"keeps the payment, key and reason after a lost response, even when another row asks to open"`:** a 503,
    then `open(otherPayment)`. The dialog still names `PAY-0002`, the reason is locked, and "Coba lagi" sends
    `key-1` with the same body.
  - **`"a spent key shows SpentKeyAlert and only Mulai form baru starts over"`:** `CONFLICT` shows the alert.
    `open(otherPayment)` still shows it; after "Mulai form baru" the next send uses `key-2`.
  - **`"PAYMENT_CREDIT_CONSUMED and PAYMENT_NOT_VOIDABLE are definite"`:** the message shows, the reason stays
    editable, and a new target can be opened.
  - **`PaymentHistoryTable.test.tsx`, `"offers Batalkan only on POSTED rows and only with onVoid"`.**
  - **`ContractDetailView.test.tsx`, `"keeps an unknown void across a tab switch"`:** a 503, switch to Jadwal
    and back, click "Batalkan", and the same dialog shows "Coba lagi".
- [ ] **Step 2: Run** `npx vitest run components/payments components/contracts`. Expected: the new tests FAIL.
- [ ] **Step 3: Implement** per the Interfaces block and FE §2.11.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(t40): void payment dialog on the Pembayaran tab`.

### Task 5: Penalty waive/reduce dialog and the Jadwal action

**Files:**
- Create: `frontend/components/contracts/PenaltyAdjustmentDialog.tsx`,
  `frontend/components/contracts/PenaltyAdjustmentDialog.test.tsx`
- Modify:
  - `frontend/components/contracts/InstallmentTable.tsx` (an optional `onAdjustPenalty?: (installment) =>
    void`; when given, an action column whose "Denda" button shows only where
    `compareMoney(penalty_amount, "0.00") > 0`)
  - `frontend/components/contracts/ContractDetailView.tsx` (mounts the dialog and passes `onAdjustPenalty` only
    for `canWrite && status === "ACTIVE"`)
  - `frontend/components/contracts/InstallmentTable.test.tsx`

**Interfaces:**
- Consumes: `useAdjustPenalty` (Task 2), `OperationDialogHandle<Installment>`, `validateReason` (Task 4),
  `normalizeMoney`, `compareMoney`.
- Produces:
  - `PenaltyAdjustmentDialog({ contractId, canStartNew, ref })`, with the same operation structure as Task 4.
  - `validatePenaltyAmount(type, input, remaining): { amount: Money } | { error: string }`. WAIVE returns
    `remaining`. REDUCE needs normalized money > 0 and ≤ remaining; otherwise "Jumlah harus lebih dari 0,
    maksimal 17 digit bulat dan 2 desimal." or `Melebihi sisa denda (${formatMoney(remaining)}).`

- [ ] **Step 1: Write the failing tests.**
  - **`validatePenaltyAmount` table:** WAIVE gives `remaining`; REDUCE of `"0"`, `"-1"`, `"1.234"`, remaining
    plus 0.01 is an error; REDUCE equal to remaining is accepted.
  - **`"waives the whole remaining penalty"`:** the body has `adjustment_type: "WAIVE"`, `amount` equal to the
    installment's `penalty_amount`, and the key header; the toast shows the new `effective_penalty`.
  - **`"reduces by the typed amount"`.**
  - **`"PENALTY_EXCEEDS_EFFECTIVE keeps the key and lets the amount be corrected"`:** 409, the message shows,
    edit the amount, and the resend uses `key-1` with the new body.
  - **`"keeps installment, key and body after a lost response when another row asks to open"`.**
  - **`"a spent key shows SpentKeyAlert"`.**
  - **`InstallmentTable.test.tsx`, `"shows the Denda action only with onAdjustPenalty and penalty left"`.**
- [ ] **Step 2: Run** `npx vitest run components/contracts`. Expected: the new tests FAIL.
- [ ] **Step 3: Implement** per the Interfaces block and FE §2.12. Use a radio group or two buttons for
  WAIVE/REDUCE; the amount input is read-only for WAIVE.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(t40): penalty waive/reduce dialog on the Jadwal tab`.

### Task 6: Verify and close T40

**Files:**
- Modify: `docs/tasks.md` (T40 status, implementation note, Completed Work row, Current Project State),
  `docs/PROGRESS.md` (the T40 tick under Sprint 10)

- [ ] **Step 1: Run both gates:** backend `./gradlew check`; frontend `npm test`, `npm run lint`,
  `npm run typecheck`, `npm run build`. Expected: all green. Record the counts (frontend baseline: 318 tests in
  32 files).
- [ ] **Step 2: Close the ticket**, adding a dated implementation note with both gates' counts and the decisions
  made in execution.
- [ ] **Step 3: Commit** `docs(t40): close T40 in the backlog and progress log`, push to the `serfira` remote,
  and open a PR to `main` with `--repo HansImmanuel/serfira`.
