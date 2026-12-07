# Serfira tasks

Canonical implementation backlog. From Sprint 4b onward this file supersedes the per-sprint allocation in
`05_SPRINT_PLAN.md`. The story IDs used there (A1…G6) are kept as cross-references. Business rules stay in
`01_PRD.md` → `02_TECH_SPEC.md` → `03_DOMAIN_MODEL.md` → `04_GAPS_ADDENDUM.md` → ADRs. This file points to
those documents and does not restate them.

Status values: `TODO` · `IN PROGRESS` · `BLOCKED` · `DONE` · `DEFERRED`.
Estimates use the sprint plan's points (1 pt ≈ 2–3 h; target velocity 8–13 pts per sprint).

Completed-task detail (full implementation notes for DONE work, the resolved X-table, the CR-01…CR-16
review table, and historical verification snapshots) is archived in `tasks-archive.md`; `PROGRESS.md` is the
sprint-by-sprint narrative. This file keeps the live backlog: the current-state snapshot, the compact
Completed Work index, the proposed next stories, deferred work, and open ambiguities.

---

## Current Project State

**Snapshot:** `main` @ `70da91b` (PR #33, T39, merged 2026-11-27). Sprint 0 through Sprint 8b are COMPLETE
(T10 stays DEFERRED). **Sprint 9 — Security hardening (T43–T47) is COMPLETE** (T47 merged as PR #38). **Sprint 10 —
Frontend completion & design foundation (T42 → T40 → T48, plus T49) is in progress;** T42 is DONE (PR #39), and T40
and T49 are DONE on their branches. Backend Phases 1–3 are implemented. With T40 the browser dashboard covers every operator flow, payment
void and penalty waive/reduce included. T41 is in Future / Deferred Work → Later sprints.

**Verified test counts** (2026-11-27, the T39 branch exactly as merged into `main` @ `70da91b`): backend
`./gradlew check --rerun-tasks` = **150 suites / 1177 tests / 0 failed**; frontend `npm test` = **302 tests /
31 files / 0 failed**, plus green `npm run lint`, `npm run typecheck` and `npm run build` (the production
build refuses to fall back to localhost without `NEXT_PUBLIC_API_BASE_URL`). Demo helpers
`node --test "scripts/demo/*.test.mjs"` = **30 tests / 0 failed**; `node scripts/demo.mjs --reset` exits 0
on a fresh stack, and plain re-runs against the same database exit 0. Per-task counts are in each task's
implementation note in `tasks-archive.md`. CI on `main` is red for a GitHub billing reason, not a test
failure; the local runs are the verification of record.

**Implemented (verified in source):**

- Modules `contract`, `payment`, `penalty`, `ledger`, `reporting`, `settlement`, `auth`, `shared`.
- Migrations **V1–V25** plus the `demo`-profile repeatable seed `R__demo_seed.sql`; schema is owned by
  Flyway (`ddl-auto=validate`). V25 is the latest: the nullable `idempotency_keys.request_hash_kid` (T28b).
- Daily servicing (billing → penalty → aging → consistency check) runs as the ShedLock job with `job_run`
  rows; a second job cleans expired idempotency keys (T18).
- Money paths: schedule engine, payment allocation + idempotency, billing/recognition, penalty accrual
  and waive/reduce, settlement quote/execution, credit application, payment void, write-off, double-entry
  ledger with DB backstops (ADR-008/009/011/014/017/018/019/020/021).
- **20 endpoints** under `/api/v1` (README → API): auth login/refresh/logout, contracts create/activate/
  list/detail/installments/statement, payment history, payments create/void, credit apply/read, penalty
  adjustment, settlement quote/execute, write-off, aging and outstanding reports. Every one has a
  default-deny role-matrix row (ADR-015); only the three auth endpoints are `permitAll` (ADR-022).
- Auth: Argon2id, 15-minute HS256 access token, hashed opaque refresh token with single-use rotation,
  idempotent logout, lockout (5 × `PT15M` → 423), dev-key production guard (ADR-022).
- Browser boundary: exact-origin CORS in the security chain with startup validation, an empty default, no
  credentials, and `403` before authorization for a disallowed origin (ADR-023). The frontend calls the API
  directly — no BFF or proxy.
- Frontend (`frontend/`, Next.js 16.4.6 App Router): in-memory tokens, a single-flight refresh-and-replay
  client, and a session generation that discards stale refreshes and responses. Screens: `/login`, the
  contract book (filter/search/pagination), create, activation, and contract detail with Jadwal/Pembayaran/
  Kredit/Ledger tabs (`?tab=` / `?payment=` deep links). Writes: payment (`/contracts/[id]/payments/new`),
  credit apply, early settlement (quote, countdown, execute) and write-off, each retry-safe under one
  `Idempotency-Key` per operation (FE §1.4). Reads: the statement page with filters (PAYMENT rows link to
  the payment) and `/reports/aging` and `/reports/outstanding`. Money and rates are exact decimal strings
  (ADR-024), never a float. Authorization stays server-side; the JWT `roles` only drive which buttons and
  tabs render.
- PII: AES-256-GCM envelope for `nik`/`phone`, HMAC `nik_hash`/`phone_lookup` for uniqueness and search
  (ADR-004). The key ring (`v2:<kid>:…`, legacy `v1:` still read) and the opt-in, verified, resumable
  re-keying runner with a per-`kid` retirement verdict are ADR-025 (T28a/T28b).
- Observability and CI: `X-Request-Id` + ECS JSON logs (T20); `check`, `frontend`, gitleaks,
  Dependency-Check and Compose smoke as separate CI jobs (T27, T32). No scanner is wired into `check`.
  Compose smoke also runs the demo helpers' tests and `node scripts/demo.mjs` (T34).
- Demo (T34): `scripts/demo.mjs` is a dependency-free Node script that logs in, creates and activates the
  Addendum §18 contracts through the API with dates relative to today, checks the golden schedules, pays
  (PRD scenarios 1, 2, 3 and 6), reads the statement (Σ debit = Σ credit) and the aging report, and checks
  the role split. Only the demo users are seeded.
- Outbox (T38, ADR-027): six PII-free domain events are written to `outbox_events` in their business
  transaction, in write order; a ShedLock job (`outbox-publisher`, every 5 s) logs each as one ECS line and
  marks it `SENT`; failures retry and end `FAILED`.

**Blockers and critical gaps:** none. Operational notes: the `dependencies` CI job requires the one-time
`NVD_API_KEY` secret; the keyed CI acceptance run is deferred while the GitHub account billing lock is
resolved.

**Specification/implementation discrepancies:** X-1 … X-14 are resolved except **X-9** (TS §7 repo/
package names — doc-only, DEFERRED). The resolved table is in `tasks-archive.md`.

---

## Completed Work

These items are DONE and must not be re-implemented. Long-form notes are in `tasks-archive.md`; decisions
are in the cited ADRs; the sprint narrative is in `PROGRESS.md`.

| Story | Title                                                                                                              | Reference / branch                                      |
| ----- | ------------------------------------------------------------------------------------------------------------------ | ------------------------------------------------------- |
| A1–A4 | Repo/CI/compose/README; Clock + audit + error envelope; Flyway baseline + COA; doc-number gen                      | Sprint 0, ADR-003, V1                                   |
| B1–B5 | Entities, FLAT/EFFECTIVE engine, due dates, golden tests; contract create/activate/list/detail                     | Sprint 1–2, ADR-006/007, V6/V7                          |
| C1–C4 | Ledger posting + disbursement journal; allocation engine; `POST /payments` + idempotency; billing + maturity close | Sprint 3, ADR-008/009/010/011                           |
| D1    | Penalty calculator + per-date idempotent accrual                                                                   | ADR-012, ADR-014                                        |
| T1–T6 | Phase-1 decisions; V9 integrity/ShedLock; daily billing→penalty→aging job; lazy accrual; payment retry; aging step | ADR-013, ADR-014, V9/V10                                |
| T23   | Spring Boot 4 dependency alignment (ShedLock 7.10.1, springdoc 3.1.1)                                              | PR #1, `OpenApiSmokeIT`                                 |
| T7    | RBAC enforcement + JWT identity hardening                                                                          | ADR-015                                                 |
| T8    | Aging report (`GET /api/v1/reports/aging`): read-only `reporting` module                                           | ADR-013 impl note T8                                    |
| T9    | Contract statement (`GET /api/v1/contracts/{id}/statement`): ledger read port, V11                                 | ADR-013 impl note T9                                    |
| T24   | Idempotency key lifecycle: single-use forever, 409 `IDEMPOTENCY_KEY_EXPIRED`                                       | ADR-017                                                 |
| T25   | DB accounting backstops: V12 parent-side checks, scoped `uq_journal_entry_event`                                   | ADR-008 d5 note                                         |
| T26   | Daily job robustness: `ABANDONED` + V13, keyset batching, retry backoff                                            | ADR-013 A-9 note T26                                    |
| T29   | Fix contract statement query on PostgreSQL (X-13, `42P18`)                                                         | X-13 bug task                                           |
| T11   | Phase-1 test hardening + exit verification                                                                         | commit `a8fa1a6`                                        |
| T14   | E3 Excess → `contract_credit` + credit-apply/read; V14 cap/status                                                  | ADR-009, `t14-contract-credit`                          |
| T15   | E5 Penalty waive/reduce + `EffectivePenaltyPort`; V15/V16                                                          | ADR-019, `t15-penalty-waive-effective-port`             |
| T30   | Route schedule + aging through effective penalty (ADR-019 D4, PR #7/#8 findings)                                   | ADR-019 D4, `t30-effective-penalty-reads`               |
| T12   | E1 Settlement quote: new `settlement` module, `SettlementQuoteEngine`, `POST /settlements/quote`                   | ADR-018, `t12-settlement-quote`                         |
| T13   | E2 Settlement execution: `POST /settlements`, SETTLEMENT journal, V17                                              | ADR-018, PR #10                                         |
| T16   | E4 Payment void: `POST /payments/{id}/void`, reversal journal, recompute, V18                                      | ADR-020, PR #11                                         |
| T17   | F1 Consistency-check job: fourth daily step, read-only reconciliation, V19                                         | Addendum §7.1, PR #12                                   |
| T18   | F4 Idempotency key cleanup job: daily delete of expired `idempotency_keys`, one `job_run` row, V21 index           | ADR-017, ADR-020 D3, `t18-idempotency-cleanup`          |
| T19   | F5 Write-off: `POST /contracts/{id}/write-off`, `WriteOffEngine`, V20                                              | DM §1.12, ADR-013 §1, PR #13                            |
| T27a  | Minimal CI gate: `ci.yml` runs `./gradlew check` instead of `test`                                                 | `t27a-ci-check-gate`, PR #15                            |
| T31   | Durable void idempotency key: `payment_void_idempotency` side table, V22, closes ADR-020 finding #5                | ADR-017, ADR-020 D3, `t31-durable-void-idempotency-key` |
| T20   | Observability baseline: `X-Request-Id` filter, ECS JSON logs, `request_id` on idempotency claims (X-3)             | Addendum §10, `t20-observability-baseline`, PR #18      |
| T21a  | Auth foundation: `app_user` login, Argon2id, 15-min HS256 token, active-user decoder check, demo seed              | ADR-022, PR #19                                         |
| T21b  | Auth stateful half: refresh rotation, idempotent logout, brute-force lockout, dev-key prod guard, X-14/A-14 closed  | ADR-022 D10–D13, `t21b-refresh-lockout`                 |
| T27   | CI & runtime gates: OWASP Dependency-Check (CVSS ≥ 7.0), gitleaks (history incl. merge diffs + tree), Compose smoke | CR-15, `t27-ci-runtime-gates`                           |
| T35   | Browser-client CORS boundary: exact-origin allowlist + startup validation, `CorsFilter` before the matrix, ADR-023 | ADR-023, `t35-cors-adr-023`                             |
| T32   | Frontend G2: Next.js 16.4.6 shell, in-memory session + single-flight refresh, contract list/create/detail/activate  | 06_FRONTEND_SPEC §1–§3, ADR-023, `t32-nextjs-shell`     |
| T33   | Frontend G3: payment form + allocation result, statement filters, credit apply; no `paid_at`/note input     | 06_FRONTEND_SPEC §2.6–§2.7, `t33-payment-statement-credit` |
| T34   | G5 demo: `scripts/demo.mjs` end-to-end API demo (relative dates), CI compose-smoke run, README close-out    | Addendum §18 (amended), `t34-demo-script`               |
| T36   | G1 reporting metrics: `GET /reports/outstanding` (outstanding, AR, NPL, collection rate, settlement cash), V24 | ADR-026, `t36-reporting-outstanding`, PR #28            |
| T37   | G4 report pages `/reports/aging` and `/reports/outstanding`; `customer_name` on aging rows                     | ADR-026, FE §2.9/§2.10, `t37-report-pages`, PR #29      |
| T38   | G6 outbox: six PII-free domain events written in their transaction; ShedLock log publisher, retries, `FAILED` | ADR-027, `t38-outbox-events`, PR #30                    |
| T28a  | CR-11 PII key ring: `v2:<kid>` envelope, candidate lookups, ring validation + guard on every member         | ADR-025, `t28a-pii-key-ring`, PR #31                    |
| T28b  | CR-11 re-keying pass + `request_hash_kid` (V25): verified resumable re-key, kid-aware replay, retirement verdict | ADR-025 D8–D10, `t28b-pii-rekey`, PR #32                |
| T39   | FE payments tab, settlement modal and write-off dialog; `GET /contracts/{id}/payments`                       | plan T39, FE §2.4/§2.7/§2.8, `t39-payments-settlement-writeoff`, PR #33 |
| T46   | Credit applications record their component (V26 + backfill); effective penalty, payment headroom, caps, write-off and settlement count credit-funded resolution | Sprint 9, ADR-019/ADR-009 addenda, `t46-credit-application-component` |
| T47   | Login lockout per account and client source (V27 `login_failure`); per-source auth rate limit, 429 `RATE_LIMITED` | Sprint 9, ADR-022 D12/ADR-023 D8 addenda, `t47-login-lockout-per-source` |
| T45   | Payment void locks the contract row (`FOR UPDATE` + version bump) so it serializes with settlement and MATURITY closers | Sprint 9, ADR-020 D5 addendum, `t45-void-closer-serialization` |
| T44   | Request-body bounds: 64 KiB cap (declared + chunked) → 413, JSON name length, no form/multipart parsing, springdoc demo-only | Sprint 9, ADR-016/ADR-005 addenda, `t44-request-body-bounds` |
| T43   | Dependency security patches (Jackson 3.1.7 / 2.21.7, Tomcat 11.0.25, bcprov 1.85) + 64-char decimal text bound | Sprint 9, `t43-dependency-and-money-bounds`             |
| T42   | T39 follow-ups: shared spent-key alert, `SESSION_CHANGED` as an unknown outcome, settlement countdown/instant/re-quote fixes, payment history order and badge | Sprint 10, `t42-t39-follow-ups` |
| T40   | Keyed penalty adjustment (V29, `PENALTY_EXCEEDS_EFFECTIVE`, cleanup-covered); void dialog on Pembayaran and waive/reduce dialog on Jadwal | Sprint 10, ADR-019 addendum, FE §2.11/§2.12, `t40-void-penalty-screens` |
| T49   | Dev-only instant-navigation validation limited to opted-in segments (`manual-warning`), since the dashboard renders behind the client-only `AuthGuard` | Sprint 10, ADR-023 D2, `t49-instant-validation-auth-guard` |
| T48   | Konsol design standard: tokens with a contrast proof, one status mapping, shared page header, summary strip and empty panel, dev-only style guide; all eight pages moved onto them | Sprint 10, ADR-028, FE §2.4/§3.6, `t48-design-foundation` |
| —     | Pre-Sprint hygiene: PII at rest/resource server; V8 SYSTEM; input DoS bounds (ADR-016)                             | ADR-004/005/016, V2–V5, V8                              |

### Sprint summaries (detail in the archive)

- **Sprint 4 — Phase-1 Close (4b/4c/4d):** COMPLETE. T1–T9, T11, T23–T26, T29 DONE; T10 DEFERRED.
- **Sprint 5 — Settlement, Credit & Waiver (Epic E):** COMPLETE. T14, T15, T30, T12, T13 DONE (ADR-018,
  ADR-019).
- **Sprint 6 — Void, Consistency & Write-off:** COMPLETE. T16, T17, T19, T18 (PR #14), T27a (PR #15) and T31
  (PR #16 + review fixes PR #17) DONE.
- **Sprint 6b — Phase-2 security boundary + CI hardening:** COMPLETE. T20 (PR #18), T21a (PR #19), T21b
  (PR #20) and T27 DONE. T27's keyed CI acceptance run is deferred while the GitHub account billing lock is
  resolved; the workflow, scanners and smoke test are implemented and locally verified.
- **Sprint 7 — Frontend Core & Demo:** COMPLETE. T35 (PR #22), T32 (PR #23), T33 (PR #24) and T34 (PR #25)
  DONE. The operator flow runs in the browser and `node scripts/demo.mjs` replays it against the API.
- **Sprint 8 — Reporting, Outbox & PII Key Rotation:** COMPLETE. T36 (PR #28), T37 (PR #29), T38 (PR #30),
  T28a (PR #31) and T28b (PR #32) DONE: Phase 3's reporting and event foundation, and CR-11.
- **Sprint 8b — Payments, Settlement & Write-off UI:** COMPLETE. T39 (PR #33) DONE. Plan:
  `docs/superpowers/plans/2026-11-27-t39-payments-settlement-writeoff.md`.

---

## Sprint 9 — Security hardening

Goal: apply the outstanding dependency security patches, bound what a request can make the server do before
validation, and close two money-state consistency gaps found in an internal review (2026-11-29).
Scope: T43–T47 (≈21 pts). Exit: every task DONE with a green local `./gradlew check`.

### T46 — Count credit-funded resolution per component

Status: DONE
Estimate: 8 pts

Implementation note (2026-12-05): V26 adds `contract_credit_application.component` and backfills existing rows
by replaying the waterfall per installment against what POSTED payments left of each component, splitting a row
that spans components; the migration aborts if the per-contract result differs from the CREDIT_APPLICATION
journal. `CreditFundedResolutionPort` exposes the credit-funded amounts per installment and component.
`EffectivePenaltyService` counts credit-paid penalty as paid, which corrects the waiver pre-check, the displayed
penalty, and the write-off and settlement splits; `InstallmentReceivable.creditFunded` lets the payment engine
count credit as already allocated (ADR-009's "accepted allocation never fails at COMMIT" holds again). Both V23
cap functions are replaced to subtract credit-funded amounts. The credit engine now reads the paid penalty
instead of replaying penalty from the lumped total (penalty can accrue after a payment paid interest). ADR-019
and ADR-009 addenda. Review follow-up: V28 runs the component-cap trigger on credit-application writes too, and
ADR-019 lists the two histories the V26 replay cannot classify. Verified: `./gradlew check --rerun-tasks` = 152 suites / 1187 tests / 0 failed
(branch `t46-credit-application-component`).

Goal: receivable resolved by a credit application counts as resolved, per component, for every later reader.
Scope: V26, `ContractCreditApplication`, `CreditFundedResolutionPort`/`Service`, `EffectivePenaltyService`,
`InstallmentReceivable`(`Service`), `PaymentApplicationService`, `CreditAllocationInput`,
`ContractCreditCommandService`, `SettlementQuoteCommandService` (comment).
Business Rules: ADR-019 effective = gross − adjustments − penalty already paid (payments and credit); ADR-009
an accepted allocation never fails at COMMIT; write-off credits each `PIUTANG_*` by exactly its remainder.
Dependencies: must merge before T47 (V26 before V27), and T47 straight after: V28 is newer than T47's V27, so a
database migrated from main between the two merges rejects V27 (`node scripts/demo.mjs --reset`).
Acceptance Criteria: a waiver above the penalty credit left is 409 and its raw INSERT fails at COMMIT; a payment
after credit allocates only what is left and the next payment commits (penalty-funded and interest-only credit);
a write-off after credit-paid penalty leaves every `PIUTANG_*` at zero; a settlement neither prices nor charges
credit-paid penalty; the backfill splits a spanning row and conserves its total.
Tests: `CreditFundedResolutionIT`, `V26BackfillIT`, `CreditApplicationEngineTest`. A raw credit application
beyond a component fails at COMMIT.
Risks: a database whose replay disagrees with its journal cannot migrate until it is corrected by hand; no
production database exists yet. No reconciliation job is added (decided in the plan).
### T45 — Serialize payment void with contract closers

Status: DONE
Estimate: 3 pts

Implementation note (2026-12-05): `PaymentVoidService.checkVoidEligibility` reads the contract through the new
`ContractRepository.findByIdForVoid` (`PESSIMISTIC_FORCE_INCREMENT`: `FOR UPDATE` plus a version bump) as the
void's first contract read. A closer that committed first is seen as CLOSED (SETTLEMENT rejected, MATURITY
reopened by the recompute); a closer that runs second blocks on the row lock and then fails its versioned
contract update, so settlement answers 409 `STALE_SETTLEMENT_QUOTE` and the payment retry re-reads the voided
schedule. Settlement and write-off need no lock of their own, because both write the contract row they close.
The all-EXCESS payment vs settlement race (no credit row on a CLOSED contract) is not covered: it needs the
payment path to lock the contract too, and is in Deferred. Review follow-up: the closers update credit or
installment rows before the contract row, the opposite order to the void, so a deadlock (`40P01`) is possible; the
new `LockConflicts` makes all six retrying services (payment, void, settlement, write-off, credit application,
penalty waiver) retry it like an optimistic-lock conflict, so it ends in a 409, never a 500. ADR-020 D5 addendum.
Verified:
`./gradlew check --rerun-tasks` = 153 suites / 1198 tests / 0 failed (branch `t45-void-closer-serialization`).

Goal: a payment void and a transaction that closes the same contract never both commit on stale state.
Scope: `ContractRepository`, `PaymentVoidService`, `PaymentVoidApplicationService` Javadoc, ADR-020.
Business Rules: ADR-020 D5 — a void of a payment on a SETTLEMENT-closed contract is rejected; a void that
demotes an installment of a MATURITY-closed contract reopens it.
Dependencies: none.
Acceptance Criteria: a settlement that starts while a void holds the contract waits, then fails 409
`STALE_SETTLEMENT_QUOTE`; void and settlement racing never both commit; void and a maturity-closing payment
racing never leave a CLOSED contract with an installment below PAID.
Tests: `PaymentVoidCloserRaceIT`.
Risks: every void now takes a contract row lock; voids are rare, operator-only writes.

### T47 — Login lockout per account and source, plus a per-source rate limit

Status: DONE
Estimate: 5 pts

Implementation note (2026-12-05): V27 moves lockout state to `login_failure (user_id, source_key, …)` and drops
`app_user.failed_login_attempts` / `locked_until`; the arithmetic moved unchanged from `AppUser` to
`LoginFailure`. The source is `getRemoteAddr()` (a client-sent `X-Forwarded-For` is ignored). Both recorders
still lock the `app_user` row first, so one account's failures and successes serialize across sources; a
success deletes that source's row. `SYSTEM` (non-interactive) is treated as an unknown username: dummy Argon2,
no state. `LoginRateLimitFilter` allows 20 `POST /auth/login` and, in a separate window, 20 `/auth/refresh` per source
per minute and answers 429 `RATE_LIMITED` with `Retry-After`; logout is never limited. The frontend shows the
wait in Indonesian and keeps the session when a refresh is rate limited. `ClientSource` never resolves a name. Review
fixes: the limiter runs in the security chain after CORS (the 429 is readable cross-origin, `Retry-After`
exposed) with a decoded-path matcher; IPv6 sources are keyed by /64; `server.forward-headers-strategy=none`. ADR-022 D12 and ADR-023
D8 addenda. Verified: `./gradlew check --rerun-tasks` = 157 suites / 1216 tests / 0 failed; frontend 305 tests / 31 files, lint and
typecheck green (branch `t47-login-lockout-per-source`, stacked on T46).

Goal: an anonymous caller who knows a username can no longer lock its owner out, and one source cannot spend
unbounded Argon2 work on login attempts.
Scope: V27, `LoginFailure`(`Repository`), `AppUser`, `AuthService`, `LoginAttemptRecorder`,
`SuccessfulLoginRecorder`, `AuthController`, `LoginRateLimiter`, `LoginRateLimitFilter`(`Configuration`),
`ErrorCode.RATE_LIMITED`, properties, demo seed, `frontend/lib/api.ts`.
Business Rules: ADR-022 D12 (5 failures / 15 minutes, 423 with the remaining window), now per source; ADR-023 D8.
Dependencies: T46 merges first (V26 before V27); the PR is based on the T46 branch.
Acceptance Criteria: five failures from A lock A, and the right password from B answers 200; a success from B
leaves A's lock; a varying `X-Forwarded-For` from A still locks A; `SYSTEM` and unknown usernames write no state
and both pay Argon2; the 21st auth request from one source in a minute is 429 with `Retry-After` (unknown
usernames included; refresh has its own window, so failed logins never block it, and logout is never 429),
another source is unaffected, and the window reopens after a minute; a 429 on refresh keeps the client session; the tracked-source map never exceeds its bound.
Tests: `AuthLockoutIT`, `LoginRateLimitIT`, `LoginRateLimiterTest`, `LoginFailureTest`, `ClientSourceTest`,
`frontend/lib/api.test.ts`.
Risks: behind a reverse proxy without `server.forward-headers-strategy`, every request shares the proxy's
address, so the lock and the rate limit collapse to per-account and global; ADR-022's addendum says how to opt in.

---

## Sprint 10 — Frontend completion & design foundation

Goal: close the polish parked at the T39 reviews, give the last two write endpoints a screen (with the
penalty adjustment made retry-safe first), and set the frontend design standard before the LMS roadmap adds
screens. Planned 2026-12-06.
Scope: T42 → T40 → T48, plus T49 (≈14 pts). Exit: every task DONE with green local frontend `npm test`, `npm run lint`,
`npm run typecheck` and `npm run build`, plus a green `./gradlew check` for T40's backend half.

### T42 — T39 follow-ups

Status: DONE
Estimate: 2 pts
Plan: `docs/superpowers/plans/2026-12-06-t42-t39-follow-ups.md`

Decision (2026-12-06): `SESSION_CHANGED` counts as an unknown outcome (FE §2.4, §2.8). `apiFetch` throws it
(status 401) after discarding a response the server may have committed, so unlike a server 401 to a first attempt
it settles nothing about the write. (A server 401/403 to a retry already leaves an unknown outcome unknown.)

Decision (2026-12-06, supersedes the badge criterion below): the payment status badges keep the API's domain
terms (POSTED/VOIDED), like the contract and installment badges, whose labels deliberately stay the domain term
so they match the API and the ledger. Translating only the payment badge would split the badges across two rules;
any label policy change belongs to T48.

Implementation note (2026-12-06): `components/shared/SpentKeyAlert` replaces the four copies in the credit,
settlement and write-off dialogs and the payment form (which now shows the error code like the others).
`isOutcomeUnknown` treats `SESSION_CHANGED` as unknown, so a dialog offers only a same-key retry; the payment form
needed no change, since it keeps its key after any error. Settlement: `quoteLifetimeMs` returns 0 for a malformed
instant (expired, re-quote offered) instead of throwing during render; the countdown ticks only while open and
unexpired, with a zero-delay tick so a reopened dialog catches up; a client- or server-sent
`CREDIT_EXCEEDS_SETTLEMENT` offers a new quote once the quote expires. The write-off counter shows the trimmed
length. Payment history: `aria-controls` is set only while the allocation row is rendered; allocations of an
installment the schedule does not know yet stay together (in order of first appearance, then waterfall rank); a
shared `PaymentStatusBadge` sits beside the contract and installment badges. Final review fix: the settlement
tests restore their timer spies before uninstalling the fake clock, so later tests keep a working
`setInterval`. Deferred minors: a reopened countdown can paint the stale time for one frame before the catch-up
tick (the server still rejects an expired quote); `PaymentStatusBadge` may move with T48. Verified: frontend
`npm test` = 318 tests / 32 files / 0 failed, plus green `npm run lint`, `npm run typecheck` and `npm run build`
(branch `t42-t39-follow-ups`).

Goal: the T39 dialogs share one spent-key alert, and the review findings parked at T39 are fixed.
Scope: `lib/idempotency.ts`, a new shared spent-key alert in `components/shared/`, `ApplyCreditDialog`,
`SettlementDialog`, `WriteOffDialog`, `RecordPaymentForm` (if it fits the shared alert), `lib/settlement.ts`,
`PaymentHistoryTable`.
Business Rules: FE §1.4 and ADR-017 (one key per operation; a spent key never resubmits; an unknown outcome only
retries with the same key and body).
Implementation Notes: the alert takes the operation's title, the "check first" sentence and `onRestart`, so each
dialog keeps its own wording. `isOutcomeUnknown` returns true for an `ApiError` whose code is `SESSION_CHANGED`
whether or not the outcome was already unknown.
Dependencies: none.
Acceptance Criteria:
- One spent-key alert component, used by the credit, settlement and write-off dialogs.
- The write-off counter shows the trimmed length that validation counts.
- The settlement countdown interval stops once the quote expires and while the dialog is closed.
- A malformed `quoted_at`/`valid_until` no longer throws during render: the quote counts as expired and offers
  a re-quote.
- Payment history `aria-controls` only points at an allocation row that is rendered.
- Allocations keep waterfall order inside each payment while the schedule is unloaded.
- ~~The VOIDED/POSTED badges read in Indonesian, like the rest of the UI.~~ Superseded by the badge decision
  above: they keep the domain terms.
- After a `CREDIT_EXCEEDS_SETTLEMENT` block, a re-quote is offered once the quote expires (FE §2.8 error table).
- A write that fails with `SESSION_CHANGED` offers only a same-key retry, in every keyed write form.
Tests: `idempotency.test.ts` (`SESSION_CHANGED` is unknown), `settlement.test.ts` (malformed instant), the
existing dialog and `PaymentHistoryTable` tests extended for each item.
Risks: low; frontend only. The shared alert changes four dialogs' markup, so their tests move with it.

### T40 — Payment void and penalty waive/reduce screens

Status: DONE
Estimate: 7 pts
Plan: `docs/superpowers/plans/2026-12-06-t40-void-penalty-screens.md`

Decision (2026-12-06, at planning): the UI requires a void reason (trimmed, at most 500) although the API keeps it
optional, because a void reverses money like a write-off. The penalty reason gets `@Size(max = 500)` in the API
and the same bound in the UI. The key backstop is a `penalty_adjustment.idempotency_key` column with a partial
unique index (V29), the payment/settlement pattern, because an adjustment creates its own row. Both dialogs mount
in Contract Detail outside the Tabs. FE spec §2.11 and §2.12 hold the screen rules.

Decision (2026-12-06): `POST /penalty-adjustments` gets an `Idempotency-Key` before its screen is built. Without
one, a resent REDUCE after a lost response lowers the penalty twice, because the server only rejects amounts above
what is left. Every other money write is already keyed (ADR-017).

Implementation note (2026-12-06): the adjustment runs inside `IdempotencyService.execute` like write-off, with
validation before the claim so a 400 never spends a key. Over-waive answers 409 `PENALTY_EXCEEDS_EFFECTIVE` and
rolls the claim back. The final review found that the T18 cleanup allow-list did not include this endpoint, so V29
was never load-bearing; the endpoint is now cleaned up like payment void, and the service checks the V29 column
before any business guard, so a spent key always answers `IDEMPOTENCY_KEY_EXPIRED`. Frontend: `useVoidPayment`,
`useAdjustPenalty`, `VoidPaymentDialog` ("Batalkan" on POSTED rows when the contract is ACTIVE or MATURITY-closed)
and `PenaltyAdjustmentDialog` ("Denda" on Jadwal rows with penalty left, ACTIVE only), both mounted outside the Tabs
and opened through `OperationDialogHandle.open(target)`. An operation and its key exist only once a row opens it;
a settled dialog switches target under the same key (every definite 4xx rolled the claim back), an unresolved one
reopens on its own target. `validateReason` moved to `lib/reason.ts`. Execution decisions: the void dialog's close
button reads "Tutup"; final refusals (`PAYMENT_NOT_VOIDABLE`, `PAYMENT_CREDIT_CONSUMED`, `PAYMENT_NOT_FOUND`;
`CONTRACT_STATE_INVALID`, `NOT_FOUND`) disable the send until reopened; the over-max message shows the exact
scale-2 remaining, since `formatMoney` rounds to whole rupiah; the penalty dialog reads the remaining penalty from
the latest schedule and resends the body it actually sent on a retry. Deferred minors: the row openers are gated,
so the "mounted whatever the status" note above is weaker than stated (a lost WAIVE that MATURITY-closes the
contract cannot be reopened from a row; if it committed the schedule shows it); `PenaltyAdjustmentRetryingServiceTest`
still models the over-waive as `ConflictException`; a few dialog tests could assert more (same-key reuse on a
target switch, the full replayed body, penalty final codes and a Jadwal tab switch); WAIVE with no penalty left
shows the amount-format message. PR review (CodeRabbit, 2026-12-06): Contract Detail now shows "Lanjutkan
pembatalan pembayaran" / "Lanjutkan penyesuaian denda" while an operation is unresolved, so the deferred
reachability gap above is closed; both dialogs return focus to their opener (or the active tab) on close; and a 2xx
without `data` is an unknown outcome (`requireWriteResult`, a same-key retry only). Verified: backend `./gradlew check` = 1262 tests / 162 classes / 0 failed;
frontend `npm test` = 359 tests / 36 files / 0 failed, plus green `npm run lint`, `npm run typecheck` and
`npm run build` (branch `t40-void-penalty-screens`).

Goal: an ADMIN_OPERASIONAL operator can void a posted payment and waive or reduce an installment's penalty from
the contract detail screen, and every money write is retry-safe.
Scope:
- Backend: `PenaltyAdjustmentController`, `PenaltyAdjustmentRetryingService`, `PenaltyAdjustmentService`, a
  V29 migration for the durable key backstop, and an ADR-019 addendum.
- Spec: new FE spec sections for the void action and the penalty dialog (T39 Decision 12 left void out of the
  spec).
- Frontend: a void dialog on POSTED rows of the Pembayaran tab, and a waive/reduce dialog on an installment in
  Jadwal, with their hooks and types.
Business Rules: ADR-020 (void: reason optional at ≤ 500, `PAYMENT_NOT_VOIDABLE`, `PAYMENT_CREDIT_CONSUMED`;
allowed on ACTIVE and MATURITY-closed contracts). ADR-019 (append-only adjustment, amount ≤ the remaining
effective penalty, ACTIVE contracts only). ADR-017 (single-use key, replay of an identical retry, `CONFLICT` for
a reused key, `IDEMPOTENCY_KEY_EXPIRED`). Addendum §3.4 (both ADMIN_OPERASIONAL only).
Implementation Notes:
- **Key backstop:** follow the payment (`uq_payment_idempotency`) or void (T31, `payment_void_idempotency`)
  precedent, so the key stays spent after T18's cleanup deletes the claim row; the plan picks which one.
- **Error codes:** the over-waive answer is `CONFLICT` today, which is also the reused-key code. It gets its
  own code (like `CREDIT_EXCEEDS_BALANCE`), so `isSpentKeyError` stays trustworthy on this endpoint.
- **WAIVE vs REDUCE:** WAIVE sends the installment's remaining penalty (the schedule's `penalty_amount` is
  already the remaining effective penalty), shown read-only. REDUCE takes an amount up to it.
- **Dialog rules:** both dialogs follow the T39 rules (one key per operation, `isOutcomeUnknown`, the T42
  spent-key alert) and are mounted whatever the contract status, so an unknown outcome can always be resolved.
- **Spec questions for the FE spec sections:** whether the UI requires a void reason (the API does not), and
  the penalty reason's bound (the column is `TEXT`).
- **After success:** refetch the contract, schedule, payments, credit and statement queries.
Dependencies: T42 (shared spent-key alert).
Acceptance Criteria: a penalty adjustment retried with the same key replays the first result and writes once; the
same key with a different body is 409 `CONFLICT`; an over-waive answers the new code and leaves the key usable;
a missing key is 400. Void is offered only on POSTED rows and penalty adjustment only on installments with
penalty left, both only to ADMIN_OPERASIONAL. Each dialog handles every documented error code, its unknown-outcome
retry, and its spent-key restart.
Tests: a backend IT for the keyed adjustment (replay, reuse, expiry backstop after cleanup, over-waive code);
dialog and hook tests for void and adjustment; `scripts/demo.mjs` updated if it calls the adjustment endpoint.
Risks: the endpoint's contract changes (a key is now required); the only callers are this frontend and the
tests. Choosing the wrong backstop would let a key be reused after cleanup, so the plan states why its choice holds.

### T48 — Frontend design foundation

Status: DONE
Estimate: 4 pts
Design: `docs/superpowers/specs/2026-12-07-t48-design-foundation-design.md`; plan:
`docs/superpowers/plans/2026-12-07-t48-design-foundation.md`; ADR-028.

Implementation note (2026-12-07): the **Konsol** standard (ADR-028) replaces the stock shadcn/ui theme. Tokens in
`app/globals.css` are mirrored in `lib/designTokens.ts`, whose test proves both agree and every contrast pair meets
its minimum. Atkinson Hyperlegible Next with tabular figures (`.num`); one status mapping with a neutral fallback
(`StatusLabel`, `statusRowAttributes`); row layering by `data-tone`/`data-tint`/`data-highlighted`; shared
`PageHeader`, `SummaryStrip` and `EmptyPanel`; a development-only `/dev/styleguide` (404 in production). All
eight pages and their dialogs moved onto them. Contract Detail gets the API-only summary strip (Outstanding,
Plafon, Tenor, Bunga, Tanggal efektif, moved out of the Pembiayaan panel) and a right fact rail from a 1440px
viewport (below the tabs under that, three across from 1200px). No
behaviour, copy or API change; tests changed only in markup selectors, plus new tests for the token proof,
status mapping, shared components, style guide guard, row tones, the draft strip, the aging summary row, the
tabs default, the rail breakpoint, the field label size and loaded font weights, strip dividers and one-line
values, and the expanded payment row. Verification: frontend `npm test` = **457 tests / 45 files / 0 failed**, `npm run lint`,
`npm run typecheck` and `npm run build` green; no file outside `frontend/` and `docs/` changed.

Visual check (2026-12-07, demo stack via `node scripts/demo.mjs --up`, dev server): signed in as `admin`,
`finance` and `manager`; checked the list, Contract Detail (Jadwal, Pembayaran, Kredit tabs, Write-off dialog
opened and cancelled), statement, record payment, create contract (empty submit shows the invalid state), aging
and outstanding at 1280px, and Contract Detail, the list and outstanding at 375px (no page-level horizontal
overflow; tables scroll in their own container). A payment POST forced to fail in the browser showed the error
alert; `finance` on `/contracts/new` showed the write-denied notice; `manager` on a statement showed
`AccessDenied`; an unmatched search showed the empty panel. The 17-digit amount, every status label and the OVERDUE row
layering were checked in `/dev/styleguide`, because the demo data has no overdue or voided rows; the highlighted
VOIDED row is pinned by a `PaymentHistoryTable` test, not checked visually. The check found one defect, fixed with a test: `TabsList` defaulted to the pill variant, so the active tab
was not cobalt.

Review follow-ups (2026-12-07): the final review found the rail's two-column fact lists clipping a 16-digit NIK
and ceiling amounts, and the 10-column schedule scrolling beside the rail at 1280px. The owner chose a 1440px
rail breakpoint: the fact lists are one column at every width and values wrap. Also fixed: the danger button
gained its own foreground and hover tokens and the primary button a hover token; the contrast test now covers
every documented foreground/background pair (49 pairs), and `sidebar-ring` moved to `#A8B3C0` because cobalt
failed 3:1 on the sidebar; strip dividers stay aligned when cells wrap and strip values stay whole when they fit and wrap
rather than clip when wider than the strip; field labels are 12px regular; only the loaded weights 400 and 700 are used (a test scans for others);
the expanded payment row keeps a row-hover background; unused `next-themes` was removed. Measured in the browser
with a 16-digit NIK and 17-digit amounts injected: at 820, 1280 and 1439px the panels sit below the tabs
(stacked at 820, three across at 1280 and 1439), at 1440 and 1600px they form the 300px rail; no fact clipped and
no page-level overflow at any width; the schedule fits its column at 1280px and up and scrolls in its own
container at 820px. Row layering (plain, hover, selected, overdue and their combinations, plus a keyboard-focused
row action) was checked by computed style in `/dev/styleguide`, where every status keeps its text label.

CodeRabbit follow-ups on PR #41 (2026-12-07): the style guide answers 404 unless `NODE_ENV` is `development`
(test and unset included); its sample dialog's Close button closes it; strip values wrap rather than clip when
wider than the strip (checked at 320px and with 200% text); the strip test binds every figure to a distinct
value; the plan's stale `sidebar-ring`, rail breakpoint and guard instructions are amended. The dev server logged
"Failed to find font override values" for Atkinson Hyperlegible Next on every request (new with T48: next/font has
no fallback metrics for it); the font now loads with `adjustFontFallback: false` and a system fallback stack, and
neither the dev log nor the build warns. The dev-only "Could not validate … instant navigation" errors are not
from T48: `main` logs them too, because `AuthGuard` renders the dashboard pages only on the client.

Goal: a documented frontend design standard that later screens build on, applied to every existing page.
Scope: an ADR amending `06_FRONTEND_SPEC.md` (its header philosophy and §5's "Custom design system / branding"
line), `app/globals.css`, `components/ui/`, `components/shared/`, and the existing pages.
Business Rules: none (presentation only). Money stays exact decimal strings (ADR-024), and authorization stays
server-side.
Implementation Notes: the visual direction, tokens, pattern set and how the standard is documented are decided
with the owner when the story starts, recorded in the ADR, then implemented. They are deliberately not settled
here.
Dependencies: T40, so the standard is applied to the final set of screens in one pass.
Acceptance Criteria: the ADR is accepted and the FE spec amended; every existing page follows the standard; no
behaviour changes (the existing tests pass unchanged apart from markup selectors).
Tests: the existing frontend suite, plus a visual check of every page with the demo data.
Risks: a restyle can hide state cues (status badges, disabled writes, unknown-outcome notices), so each page is
checked against its states, not only its default view.

### T49 — Dev-server instant-navigation validation behind the client-only auth guard

Status: DONE
Estimate: 1 pt

Implementation note (2026-12-07): `frontend/next.config.ts` sets
`experimental.instantInsights.validationLevel: "manual-warning"`, with a comment giving the reason, so `next dev`
validates instant navigation only for segments that export `instant`. Before, with `cacheComponents: true`,
Next.js 16.4.6 validated every page in development and logged `Could not validate that a segment in your UI has
instant navigation … Dropped segment` on each request to the seven dashboard pages, plus `Could not validate
instant because an error prevented the target segment from rendering` (the `NEXT_REDIRECT` from `app/page.tsx`)
for `/`. Cause: `app/(dashboard)/layout.tsx` wraps the pages in the client-only `AuthGuard` (in-memory session,
ADR-023 D2), which renders nothing on the server, so the page segment is dropped. Decision: per-segment
`export const instant = false` was rejected because the dashboard layout and every dashboard page are
`"use client"` modules, where the export is a compile error (tried on the layout: the route returned 500); it would
need a server wrapper around each page. A layout-level `false` would not cover navigations between dashboard
pages anyway. A page that later becomes server-rendered can opt back in with `export const instant = true`. No
behaviour change: the dev log now starts with Next's "Experiments: instantInsights" banner line, and the
routes answer as before (`/` 307, the rest 200). Verified: a fresh `npm run dev` with
`NEXT_PUBLIC_API_BASE_URL=http://localhost:8080/api/v1` and requests to `/`, `/contracts`, `/contracts/1`,
`/contracts/1/statement`, `/contracts/1/payments/new`, `/contracts/new`, `/reports/aging`,
`/reports/outstanding` and `/login` log no instant-navigation errors (8 before the change); frontend `npm test`
= 359 tests / 36 files / 0 failed, plus green `npm run lint`, `npm run typecheck` and `npm run build` (branch
`t49-instant-validation-auth-guard`).

Goal: `next dev` stops logging instant-navigation validation errors for routes it cannot validate by design.
Scope: `frontend/next.config.ts`.
Business Rules: none (development tooling only). The auth guard stays client-only (ADR-023 D2).
Dependencies: none (reproduced on `main` before T48).
Acceptance Criteria: a fresh dev server logs none of the errors above for the dashboard routes and `/`; the four
frontend gates pass; no behaviour change.
Tests: the existing frontend suite, plus the dev-server log check above.
Risks: segments that never opt in get no instant-navigation feedback; today no page could produce any.

---

## Future / Deferred Work

### Later sprints (proposed, detailed at their sprint planning)

Proposed stories not yet in a sprint, one row each; the one picked up is turned into a full ticket (and a
plan) at its sprint planning. T40, T42 and T48 moved into Sprint 10. T41 is independent.

| Story | Title (estimate)                                     | Carry-forward requirements |
| ----- | ---------------------------------------------------- | -------------------------- |
| T41   | `refresh_token` retention / cleanup job (≈2 pts)     | Moved from Deferred: its trigger ("schedule it with the reporting work") passed with Sprint 8. Rotation inserts a row per refresh and revoked rows are never deleted (~96 rows per user per day at a 15-minute access token). Same shape as T18: keyset delete on `expires_at`, its own ShedLock lock, one `job_run` row (ADR-022). |
| —     | Contract summary fields in the API (≈3 pts, proposed) | From T48 (ADR-028, spec §4.7): Contract Detail's summary strip shows only API-provided figures, so it omits what the contract response does not carry. Add server-computed fields to the contract detail response, for example the overdue installment count, paid and total installment counts, the next due date and the arrears amount, so the strip can show them later. The frontend must not derive them from schedule rows. Proposed only; not part of T48. |

### LMS roadmap (outline only)

The long-range path from a loan-servicing core to a complete LMS, **excluding origination** (application,
KYC, credit scoring, SLIK checks: out of scope). Outline only — each phase is broken into T-numbered stories,
estimates and ADRs at its own sprint planning. Difficulty is a rough 1–100 rating against this codebase.
Order is suggested: approvals before the writes that need them, then the most visible modules.

| Phase | Module                              | Outline                                                                                                   | Difficulty |
| ----- | ----------------------------------- | --------------------------------------------------------------------------------------------------------- | ---------- |
| L1    | Maker-checker and administration    | User-management screen, approval flow for sensitive writes (write-off, waivers, restructuring), audit-trail screen, branches, configurable products. | 55 |
| L2    | Payment integration (sandbox)       | Virtual accounts via a gateway sandbox, signed webhooks, auto-matching, unmatched-payment queue, bank-statement reconciliation. Replaces P-6. | 60 |
| L3    | Collections workflow                | DPD buckets, pre/post-due reminders, SP1/SP2/SP3 letters, collector queues, promise-to-pay, visit logs.   | 55 |
| L4    | Restructuring                       | Reschedule, tenor/rate change, grace period, payment holiday; new schedule version carrying arrears and penalty. Replaces S-5. | 75 |
| L5    | Collateral and repossession         | BPKB custody, insurance, fiduciary data (AHU registration entered by hand), repossession and sale with its loss entries. | 40–65 |
| L6    | Accounting depth                    | Chart of accounts, month-end close, GL export; ECL provisioning (PSAK 71) as its own sub-phase.           | 35 / 80 (ECL) |
| L7    | Customer portal and notifications   | Borrower login, schedule view, VA payment, WhatsApp/SMS/email notifications.                              | 50 |
| L8    | Regulatory and reporting output     | SLIK/OJK report files (generation only, no submission), CSV export (R-4), cash-in report (R-3), dashboards. | 25–50 |
| L9    | Production readiness and integration | Frontend container, deployment, backups, observability, hardening; real broker behind the outbox.        | 30–45 |

### Deferred

| Item                                                                                        | Reason                                                                                                                                                    |
| ------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------- |
| PRD C-5 update DRAFT contract                                                               | Already deferred in `05_SPRINT_PLAN.md`.                                                                                                                  |
| R-3 cash-in report, R-4 CSV export, P-6 gateway stub, S-5 restructuring                     | P2 / Fase 4 per PRD; placed in the LMS roadmap (L2, L4, L8). |
| `iss`/`aud` validation + RS256 (CR-10)                                                      | Needs a real external token issuer (ADR-005); login mints HS256 tokens in-process. Revisit when an issuer is introduced.                                   |
| Require auth for OpenAPI/Swagger outside dev                                                | ADR-005 made it public by design. T21b kept it public; revisit after T32 (the first real browser client).                                                  |
| Edge rate limiting; browser security headers beyond the Next.js / Spring Security defaults  | No public deployment yet. CORS itself is T35; the per-instance auth rate limit is T47 (ADR-023 D8 addendum); an edge limit, CSP and stricter HSTS are revisited with a deployment. |
| `login_failure` retention                                                                   | T47 deletes a source's row only on a success from it, so rows from sources that never succeed stay (inert once their lock elapses). Same shape as the `refresh_token` cleanup (T41); revisit with it. |
| Rate limiting; browser security headers beyond the Next.js / Spring Security defaults       | No public deployment yet. CORS itself is T35; the rest is revisited after the browser client exists.                                                       |
| All-EXCESS payment racing a settlement execution (T45 follow-up)                            | The payment can commit an AVAILABLE credit on a contract the settlement just CLOSED. Fixing it means the payment path locks the contract too, which serializes every payment per contract; out of T45's void-only scope. |
| Frontend container / Compose service                                                        | The demo path is `npm run dev` plus the backend Compose stack (T34); revisit when deployment is real.                                                      |
| SonarQube/SonarCloud in CI                                                                  | Decided out of scope for T27 (2026-11-07): needs a running server, an external dependency not worth it for this portfolio repo. The `org.sonarqube` plugin stays local/manual, never wired into `check` or CI. |
| Envelope-rendering `ErrorController` for container-level errors                             | Boot's default JSON leaks no internals. Low value until a browser client exists.                                                                           |
| Reconcile the V12 `assert_payment_has_allocations` backstop vs consistency check B's end-to-end IT | V12 (DEFERRABLE, rejects Σallocations≠amount at COMMIT, "zero included") makes check B's drift unstageable in the DB, so `ConsistencyCheckIT` only exercises check A; check B is covered at the engine level (`ConsistencyCheckEngineTest`). Decide whether check B needs an end-to-end guard given V12 already forecloses its drift, or document it as engine-only by design. Test-only follow-up; no production change implied. |
| Fix TS §7 repo structure (X-9)                                                              | Documentation only.                                                                                                                                        |
| Declare DB role privileges (no `TRUNCATE` / `DISABLE TRIGGER` for the app role)             | Deployment concern. No deployment exists yet.                                                                                                              |
| `outbox_events` retention for `SENT` rows                                                   | T38 drains events but never deletes them. Same shape as T18's keyset delete; revisit once a real broker or a volume concern exists. |
| Outbox retry backoff for a broker sink                                                      | T38 retries a refused event every tick (10 × 5 s ≈ 50 s, then `FAILED`; manual re-drive in ADR-027 D5). Fine for the log sink, which practically cannot fail; a broker outage longer than a minute would fail every event written in it. Add backoff (e.g. a `next_attempt_at`) with the broker. |
| Outbox claim guard for rows an instance cannot read                                         | A row with an `event_type`/`aggregate_type` unknown to an older instance (rolling deploy) fails the entity-mapped claim on every tick and never reaches `FAILED` (ADR-027 D5). Single instance today; needs a per-row guard before a multi-version deployment. |
| Historical `as_of` / metric trend snapshots                                                 | ADR-013 A-6 and ADR-026 keep reports at today only; trends need a snapshot store.                                                                         |

### T10 — Component-exact penalty base (conditional, DEFERRED)

DEFERRED — T1.a / ADR-013 kept ADR-012 decision 2 unchanged, so no code change is required unless a **new**
business decision explicitly demands component-exact penalty precision (base from unpaid principal +
recognized interest only, excluding penalty already paid; and/or a per-date historical base). If taken, this
reopens at ~3 pts: carry the component split (and business dates, if a historical base is chosen) across the
`contract` port, change `InstallmentBalance.penaltyBase`, and prove the next-day charge after a penalty-only
payment equals `rate × unpaid (principal + recognized interest)` (worked check: 1,573.33, not 1,570.19).
Depends on T1.a, T4. ADR-012 alternatives 5/6 list the rejected options.

---

## Planning Notes

### Accrue-before-resolve invariant (ADR-013; implemented for payment T4, settlement T12/T13, write-off T19)

Every flow that lowers an installment's penalty base (payment, settlement, write-off) must first bill and
accrue through its business date in the same transaction, so the run-time base equals the base actually in
force on each missing date. With no resolution in between, the base did not change. The historical-base
concern therefore reduces to:

- **Void (E4):** the base goes _up_ retroactively (A-3); ADR-020 D2 accepts the resulting undercharge on
  already-accrued dates and does not re-price them.
- **A resolution path that still skips accrual:** none remains — payment (T4), settlement (T12/T13) and
  write-off (T19) all run accrue-before-resolve. This is why T10 is conditional, not planned.

### Review history (archived)

The 2026-09-29 code review and the 2026-09-30 external review (16 findings, CR-01…CR-16) are resolved or
mapped to tasks; the full CR verdict table is in `tasks-archive.md`. The only one still open is CR-10
(RS256/`iss`/`aud`), deferred until a real issuer exists.

### Ambiguities

No open `A-n`. The resolved Phase-1 decisions (A-1…A-14) and the X-table are in `tasks-archive.md`; later
choices are recorded in ADR-023 (browser client), ADR-025 (PII key ring), ADR-026 (report metrics) and
ADR-027 (outbox).

### Dependency order (open tail)

```text
Sprint 10 (planned):
  T42 (T39 follow-ups; one shared spent-key alert) ─► T40 (keyed penalty adjustment + void and penalty dialogs)
      ─► T48 (FE design foundation; ADR amending the FE spec first) ─► L1 (LMS roadmap)
  T49 (dev-only instant-navigation validation behind the client-only auth guard) — independent, DONE
Proposed, not yet planned:
  T41 (refresh_token cleanup job) — independent
  Then the LMS roadmap L1 ─► L9 (outline above; planned phase by phase)
```
