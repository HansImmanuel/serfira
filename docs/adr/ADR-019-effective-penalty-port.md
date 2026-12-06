# ADR-019: Effective-Penalty Ownership via a `penalty`-Module Port (E5, Sprint 5 T15)

- **Status:** Accepted
- **Date:** 2026-10-05
- **Deciders:** Hans (solo developer)

---

## Context

"Effective penalty" is the penalty a customer actually owes on an installment:

```
effectivePenalty = grossAccruedPenalty − activePenaltyAllocation − penaltyAdjustment
```

where `grossAccruedPenalty` is `installment.penalty_amount` (raised by accrual), `activePenaltyAllocation`
is the penalty already paid, and `penaltyAdjustment` is `Σ penalty_adjustment.amount` for waivers/reductions
(`04_GAPS_ADDENDUM.md §16.4`, invariant 9).

Today this formula is computed in **two** places, and the `penalty_adjustment` term is read in a way the
architecture explicitly calls a temporary seam (confirmed by the Sprint 5 investigation,
`.agents/tasks/sprint5-settlement/ledger-conventions.md`):

1. The V3 cap trigger `assert_payment_allocation_component_caps()` subtracts
   `SELECT COALESCE(SUM(amount),0) FROM penalty_adjustment WHERE installment_id = …` at the DB level.
2. `InstallmentRepository.sumPenaltyAdjustmentsByInstallmentIds(...)` — a **native** two-column projection
   in the `contract` module, surfaced into `InstallmentReceivable.penaltyAdjustments`. Its Javadoc states:
   *"there is deliberately no PenaltyAdjustment entity in this module"* — the `contract` module reaches
   straight into a `penalty`-owned table because the `penalty` module did not yet expose it. This is the
   ADR-010 temporary cross-module seam.

The `penalty_adjustment` **table** already exists (V1) with its CHECK constraints
(`adjustment_type ∈ {WAIVE, REDUCE}`, `amount > 0`) and an immutability trigger, but there is **no JPA
entity, no write path, and no port** — nothing inserts an adjustment yet. Story E5 (T15) introduces
waive/reduce, which is the first writer. That is the moment to resolve the seam: a waiver must produce an
adjustment row **and** a correcting journal, and settlement (T12/T13, ADR-018) now also needs effective
penalty — so the formula is about to have a **fourth** consumer (contract, payment-cap, settlement,
reporting), multiplying the native-read seam if left as is.

The module rules (`structure` steering, ADR-001) are strict: a module must never read another module's
tables; cross-module needs go through a port interface owned by the **data-owning** module. `penalty_adjustment`
is penalty-owned. The current native read in `contract` violates that rule as an accepted temporary measure
(ADR-010). Review finding CR-14 asked for "one outstanding formula for payment snapshot, contract totals,
settlement and reporting."

---

## Decision

### D1 — The `penalty` module owns effective penalty and exposes it through a port

Introduce `com.serfira.penalty.application.EffectivePenaltyPort` with a snapshot method, e.g.:

```java
EffectivePenaltySnapshot loadEffectivePenalty(UUID contractId);
// snapshot: contractId + List<InstallmentEffectivePenalty(installmentId, grossAccrued, adjustment, effective)>
```

implemented by an `EffectivePenaltyService` in `penalty`. Consumers (`contract` totals, settlement quote
in the new `settlement` module, reporting) read effective penalty through this port rather than reading
`penalty_adjustment` directly. The payment-cap DB trigger (V3) stays as the DB backstop — the port is the
application-level single source; the trigger is defence in depth, the same two-layer pattern used for
balance and allocation totals.

### D2 — `PenaltyAdjustment` becomes a `penalty`-module JPA entity with the waive/reduce write path

T15 adds the `PenaltyAdjustment` entity (extends `Auditable` — the table has `updated_at NOT NULL`, per
ADR-008's correction), a `PenaltyAdjustmentService` that appends an adjustment (append-only; no update/
delete, enforced by the V1 immutability trigger), and the `POST /penalty-adjustments` endpoint
(ADMIN_OPERASIONAL only, `§3.4`). The entity lives in `penalty.domain`; the native projection in
`contract.InstallmentRepository` is **removed** and replaced by a call through the port.

### D3 — A waiver posts a correcting journal

Waiving or reducing recognized penalty removes a receivable the customer no longer owes:

```
Dr DISKON_PELUNASAN (or a dedicated penalty-waiver expense)   Cr PIUTANG_DENDA
```

for the adjusted amount, `ref_type = PENALTY_WAIVER`, `ref_id = penalty_adjustment.id`. The journal
reverses recognized penalty **receivable**, never the accrual history (accrual rows stay append-only; the
adjustment is a separate append-only record). The exact expense account (reuse `DISKON_PELUNASAN` vs. a
new `BEBAN_WAIVER_DENDA`) is pinned in the T15 task after confirming the COA; this ADR fixes the
**shape** (`Cr PIUTANG_DENDA`, append-only, `PENALTY_WAIVER` ref), not the final expense code. The
`uq_journal_entry_event` index may need `PENALTY_WAIVER` added if one-entry-per-adjustment is enforced at
the DB level (decided in T15 alongside the ADR-018 `SETTLEMENT` extension).

### D4 — One formula, four consumers

After T15 the effective-penalty formula exists in exactly one application-level place
(`EffectivePenaltyService`) plus the DB backstop trigger. The named read paths that resolve a per-installment
remaining penalty — the receivable snapshot (`InstallmentReceivableService`), credit-apply
(`ContractCreditCommandService`), the status recompute (`InstallmentStatusRecomputeService`), the schedule
response (`InstallmentResponse` / `ContractQueryService`) and the aging report
(`AgingReportSourceService`) — plus the `settlement` quote and the payment cap (via the trigger), all agree
by construction. This closes CR-14. **T30** routed the last two `contract` read paths (the schedule response
and the aging report) through the port.

One deliberate exception remains: the per-contract aggregate `ContractInstallmentTotals` (the contract
list/detail "Outstanding") still sums **gross** penalty, because a SQL aggregate cannot call the port; netting
adjustments there needs its own `penalty_adjustment` sum subquery and is a tracked follow-up. So D4 holds for
every per-installment remaining-penalty read path named above, with `ContractInstallmentTotals` the one
acknowledged gross-penalty aggregate (see the implementation note below).

---

## Alternatives Considered

- **Keep the native `penalty_adjustment` read in `contract`.** Rejected: it violates the module boundary
  (ADR-001), was always labelled temporary (ADR-010), and E5 + settlement would multiply the violation to
  four readers. T15 is the natural point to pay it down because it is the first writer anyway.
- **Put effective penalty in `contract` (where the receivable snapshot lives).** Rejected: `penalty_adjustment`
  is penalty-owned data; the owning module must expose it, or every cross-module rule inverts.
- **Compute effective penalty only in the DB trigger and have the app re-query raw rows.** Rejected: the
  app needs the value for pricing (settlement), response DTOs, and reporting — not just the write-time cap.
  A single application port with the trigger as backstop matches the established two-layer invariant pattern.
- **Defer the port and let settlement read `penalty_adjustment` natively too.** Rejected: it would add a
  third module reaching into a penalty table right as we are building the penalty writer, entrenching the
  seam instead of removing it.

---

## Consequences

- T15 grows slightly beyond "add waive/reduce": it also introduces the entity, the port, and the removal
  of the `contract` native read — but this is strictly smaller than the original stub implied (the table
  already exists; no `CREATE TABLE`). Net: `V15` is a thin migration (COA touch-up if a new waiver expense
  account is chosen, and possibly the `PENALTY_WAIVER` index extension), not a table creation.
- `contract.InstallmentReceivable.penaltyAdjustments` is sourced through the port after T15; the receivable
  snapshot shape is unchanged for its own consumers.
- Settlement (ADR-018 D8) depends on this port for `penalty_outstanding`; T15 therefore sequences **before**
  T12/T13, matching the Sprint 5 order T14 → T15 → T12 → T13.
- The DB cap trigger is unchanged and keeps enforcing the same formula independently, so there is no window
  where the app and DB disagree.

---

## References

- `03_DOMAIN_MODEL.md` §1.9 (penalty accrual), invariant 9
- `04_GAPS_ADDENDUM.md` §16.4 (penalty waiver audit), §3.4 (role matrix)
- ADR-001 (modular monolith; module boundary rules), ADR-010 (payment↔contract seam; the temporary native
  read), ADR-012 (penalty accrual semantics), ADR-018 (settlement; consumer of this port)
- Review finding CR-14 (one outstanding penalty formula across consumers)
- Investigation: `.agents/tasks/sprint5-settlement/ledger-conventions.md`
- Tasks: `docs/tasks.md` T15 (E5 waive/reduce)

---

## Implementation note (PR #7 review fixes)

The initial T15 implementation shipped effective penalty as `max(0, gross − adjustment)`, dropping the
`− activePenaltyAllocation` term from the Context formula. The PR #7 review (findings 2–5) corrected it:

- **F2 (money-balances):** `EffectivePenaltyService.effective(...)` now subtracts Σ POSTED `PENALTY`
  payment allocations too, so the remaining-penalty cap is `max(0, gross − Σ adjustment − Σ paid penalty)`.
  `penalty` reads the paid term through the new `payment.application.PenaltyAllocationPort`
  (`payment` owns `payment_allocation`). Migration **V16** replaces `assert_penalty_adjustment_cap()` so the
  DB cap subtracts the same `Σ PENALTY payment_allocation` term and stays numerically identical to the V3
  PENALTY cap; V16 supersedes V15's gross-only cap (V15 is left applied/unedited, forward-only).
- **F3/F4:** a waiver now recomputes the installment's resolution status from the adjustment-aware balance
  and applies the "all installments PAID → close MATURITY" rule, through the new
  `contract.application.InstallmentStatusRecomputePort`. That versioned installment write serializes
  concurrent waivers (optimistic lock), and `PenaltyAdjustmentRetryingService` retries the collision outside
  the transaction (mirroring `ContractCreditRetryingService`), so exactly one of two racing over-remaining
  waivers commits.
- **F5 (doc):** the `PenaltyAdjustmentService` Javadoc/flush comment were corrected — the deferred cap and
  journal-balance triggers fire at COMMIT, not on `flush`; the mapped 409 comes from the in-memory pre-check.
- **F1 (D4 follow-up), resolved by T30 and sharpened by the PR #8 review:** the schedule response
  (`InstallmentResponse`) and the aging report (`AgingReportSourceService`) had still read gross penalty via
  the zero-adjustment `InstallmentBalance.of(...)`. T30 routed both through `EffectivePenaltyPort`. The PR #8
  review found that T30's first cut still recomputed a second formula (`gross − Σ adjustment`) in
  `InstallmentResponse`, which dropped the `− Σ paid penalty` term. The fix:
  - `InstallmentResponse.from(Installment, Σ adjustment, effectivePenalty)` now reports the port's
    `effective` verbatim on `penalty_amount` (no local subtraction, no second clamp), while `outstanding`
    still nets only the Σ adjustment through `InstallmentBalance.of(installment, adjustment)` —
    `paidAmount` already nets the paid penalty, so the two values are each correct and mutually consistent.
    Wire shape (snake_case `penalty_amount`, scale-2) is unchanged.
  - `ContractQueryService.installments(...)` threads the port's per-installment `effective`, branching on
    status: DRAFT → empty (no schedule), ACTIVE → `loadEffectivePenalty` (409-guarded), closed →
    `loadEffectivePenaltyAnyStatus`. The closed branch (a new status-agnostic port read) fixes a reported
    defect where a closed contract's schedule reported **gross** penalty for a previously-waived installment,
    because gross `penalty_amount` is not zeroed on close. The endpoint stays 200 for every status.
  - `AgingReportSourceService` now nets the Σ adjustment into `outstanding` using a single **batch** port
    call (`loadEffectivePenalty(Collection<UUID>)`) across all ACTIVE contracts, instead of one call per
    contract (the reported O(contracts) concern).

  The status-agnostic and bulk reads are new methods on the existing `EffectivePenaltyPort` /
  `InstallmentPenaltyPort` interfaces (no new cross-module edge; no native `penalty_adjustment` read in
  `contract`; one shared `EffectivePenaltyService` helper computes the single formula). This completes D4 for
  every per-installment remaining-penalty read path.

## Addendum (2026-12-05, T46) — credit-paid penalty is penalty already paid

The formula's paid term counted only POSTED PENALTY `payment_allocation`. A credit application (T14) resolves
receivable with the same waterfall and posts the split to the ledger, but wrote no allocation and stored no
component, so penalty paid from credit stayed in `effective`. A waiver could waive it again (the V23 backstop
agreed), a settlement quote priced it again and execution charged it again, and write-off moved it to the
interest line.

- **V26** adds `contract_credit_application.component` (PENALTY / INTEREST / PRINCIPAL). Existing rows are
  backfilled by replaying the waterfall per installment against what POSTED payments left of each component;
  a row spanning components is split, and the migration aborts if the per-contract result differs from the
  CREDIT_APPLICATION journal.
- **`CreditFundedResolutionPort`** (contract-owned, one `GROUP BY installment_id, component` read) exposes the
  credit-funded amounts. `EffectivePenaltyService` adds the PENALTY part to `paidPenalty`, so
  `effective = max(0, gross − adjustment − paidByPayments − paidByCredit)`. That one change corrects every D4
  consumer: the waiver pre-check, the displayed `penalty_amount`, and the write-off and settlement
  `resolvedBeyondPenalty = resolved − paidPenalty` split.
- **`assert_penalty_adjustment_cap()`** (V26) subtracts credit-paid penalty too, so the DB backstop stays equal
  to the port.
- **`assert_payment_allocation_component_caps()`** also runs on `contract_credit_application` writes (V28, T46
  review), so a credit application that bypasses the engine and over-applies a component fails at its own COMMIT
  rather than at the next payment. Its penalty check is the same inequality as the adjustment cap.
- The credit engine itself reads `paidPenalty` instead of replaying penalty from the lumped total: penalty can
  accrue after a payment resolved interest, and the old replay then credited that paid interest again.

Covered by `CreditFundedResolutionIT` (waiver 409, raw over-waive rejected at COMMIT, payment after credit,
write-off per-account zero, settlement quote and execution) and `V26BackfillIT`.

**Known limit of the V26 backfill (review, 2026-12-06).** The replay uses each installment's *current* gross
penalty and *all* POSTED payments, not the state at each application's `applied_at`. When penalty kept accruing
after a credit was applied, or a later payment resolved the same component, the replay can assign a different
split than the CREDIT_APPLICATION journal recorded; the reconciliation then aborts the migration ("… do not
match the CREDIT_APPLICATION journal") and the application does not start. No production database exists; for a
development or demo database the remedy is `node scripts/demo.mjs --reset`. A database that must keep its data
needs the component of the offending rows set by hand from the journal before V26 runs. V26 is not rewritten as
a chronological replay because it is already applied to existing demo databases, and editing an applied
migration breaks Flyway's checksum validation.

Two histories the replay cannot get right (review, 2026-12-06). (1) A payment resolved interest, penalty then
accrued, and a credit was applied: the old engine replayed penalty from the lumped total and credited the
already-paid interest again, journaling INTEREST, while V26 assigns the same amount to the now-open PENALTY; the
reconciliation aborts, and the affected rows are an old-engine over-credit that must be corrected by hand from the
journal. (2) The journal has no installment, so reconciliation is per contract: two installments whose replay errs
in opposite components by the same amount pass it, and those installments keep a wrong per-component split
(their effective penalty is off by that amount). Neither has a SQL-only fix; both need the CREDIT_APPLICATION
journal and the payment history read by hand.

## Addendum (2026-12-06, T40) — the adjustment is keyed

The penalty waive/reduce screen (T40) needs a lost response to be safe to retry, so `POST
/api/v1/penalty-adjustments` now requires an `Idempotency-Key` and runs inside `IdempotencyService.execute`
(ADR-017), exactly like write-off. An identical retry replays the first response and the penalty drops once; the
same key with a different body is 409 `CONFLICT`; a missing key is 400 `VALIDATION_ERROR`.

- **Backstop.** The T18 cleanup job deletes expired claim rows of the endpoints in its allow-list
  (`IdempotencyKeyRepository.deleteExpiredBatch`), and T40 adds this endpoint to it. Once a claim is gone the
  same key would be free to record a second adjustment, so V29 adds `penalty_adjustment.idempotency_key` with the
  partial unique index `uq_penalty_adjustment_idempotency`. The service checks that column before any business
  guard, so a spent key always answers 409 `IDEMPOTENCY_KEY_EXPIRED` (not an over-waive or a closed-contract
  answer that would invite a corrected amount), and the index catches the race past that check. It is a column,
  not a side table as for payment void (T31), because every adjustment creates its own row (the payment and
  settlement pattern). Rows recorded before T40 keep `NULL`, which the partial index ignores.
- **Over-waive has its own code.** A waive or reduce above the remaining effective penalty answers 409
  `PENALTY_EXCEEDS_EFFECTIVE` instead of `CONFLICT`, as `CREDIT_EXCEEDS_BALANCE` did for credit (ADR-017
  addendum). On this endpoint `CONFLICT` therefore only ever means a reused key, which a client treats as spent.
  The rejection rolls the claim back, so the same key stays usable for a corrected amount.
- **Reason length.** The reason is at most 500 characters (`@Size(max = 500)`), the limit the screen enforces.

Covered by `PenaltyAdjustmentIT` (replay, different body, missing key, over-waive keeps the key, cleaned-up claim
including one whose amount no longer fits, over-long reason) and `IdempotencyCleanupIT` (the claim is cleaned up).
