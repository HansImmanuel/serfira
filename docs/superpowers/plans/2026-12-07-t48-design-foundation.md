# T48 Konsol Design Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the stock shadcn theme with the documented Konsol standard (tokens, restyled primitives, shared
patterns, a development-only style guide) and move all eight pages onto it, with no behaviour change.

**Architecture:** Token values live once in `app/globals.css` (hex, light only) and are mirrored in a typed
`lib/designTokens.ts` whose test proves both the contrast rules and that the two agree. Primitives in
`components/ui` are restyled once; new shared patterns (status indicator, summary strip, page header, empty
panel, row layering CSS) carry every repeated treatment; pages compose them. A `/dev/styleguide` route renders
every pattern and state and answers 404 in production.

**Tech Stack:** Next.js 16.4.6 App Router, React 19, Tailwind 4, shadcn/ui on `radix-ui`, `next/font/google`,
Vitest + Testing Library (jsdom).

**Spec:** `docs/superpowers/specs/2026-12-07-t48-design-foundation-design.md` (approved 2026-12-07). Read it
before Task 1; the plan argues from it and does not repeat its tables.

## Global Constraints

- Presentation only: no change to routing, data fetching, validation, idempotency keys, RBAC gating, dialog
  flow or focus return (spec §2, owner boundary 1).
- API contracts and domain statuses unchanged (boundary 2). No new frontend financial calculation, no
  aggregation of schedule rows, including counts and "next" selections (boundaries 3 and 4).
- Existing visible copy is frozen: every label, title, header, message and its capitalisation stays
  byte-identical, including "Write-off" and the "·" separators already in the copy. The only new copy is the
  style guide page's.
- Tests change only in markup selectors. A test whose assertion must change is a defect in the change, not a
  test to update (spec §8).
- No new dependencies. No `.dark` theme. No CSS case transforms (`uppercase`).
- All token values, contrast ratios, status mapping and row layering exactly as spec §4.2 to §4.4.
- Every amount through `MoneyDisplay` / `formatMoney`; `lib/format.ts` and `lib/decimal.ts` unchanged.
- All commands run from `frontend/`. The gate for every task: `npm run lint`, `npm run typecheck`, `npm test`.
  `npm run build` at Tasks 1, 5 and 10.
- Commits: conventional `type(t48): …` subject, the repo owner as sole author, no co-author or generated-by
  trailers. Never stage `.gitignore` (the owner's local change) or `audit/`.

## Review Focus

1. A status string outside the typed unions arrives at runtime: it must render as a neutral label with its exact
   text, never throw or render empty. Pinned in Task 3.
2. A DRAFT contract (`outstanding` and `start_date` null): the summary strip shows `–` for both, nothing
   disappears. Pinned in Task 6.
3. A highlighted VOIDED payment row (`?payment=` link to a voided payment): it keeps its danger edge and
   VOIDED label under the selection outline. Pinned in Task 7.
4. A production build serving `/dev/styleguide`: must answer 404. Pinned in Task 5.
5. A 17-digit amount (the `NUMERIC(19,2)` ceiling) in a strip cell and a table cell: wraps or scrolls, never
   clipped or ellipsised. The style guide's sample data includes `"99999999999999999.00"` (Task 5) and the
   visual check covers it (Task 10).

---

## File map

| File | Responsibility | Task |
|---|---|---|
| `app/globals.css` | Konsol tokens, Tailwind theme mapping, row-layering and focus CSS; `.dark` removed | 1 |
| `app/layout.tsx` | `Atkinson_Hyperlegible_Next` as `--font-sans` | 1 |
| `lib/designTokens.ts` (+ test) | Typed token hex values, `contrastRatio`, `CONTRAST_PAIRS` | 1 |
| `components/ui/*.tsx` | Restyled primitives with Konsol states | 2 |
| `components/shared/StatusIndicator.tsx` (+ test) | Tone mapping, `StatusLabel`, `statusRowAttributes` | 3 |
| `components/contracts/ContractStatusBadge.tsx` | Existing three exports delegate to `StatusLabel` | 3 |
| `components/shared/SummaryStrip.tsx` (+ test) | Metric cells, groups, secondary lines, skeletons | 4 |
| `components/shared/PageHeader.tsx` | Back link, title, status, secondary text, wrapping actions | 4 |
| `components/shared/EmptyPanel.tsx` (+ test) | Message slot plus optional action slot | 4 |
| `app/dev/styleguide/page.tsx` (+ test), `components/styleguide/StyleGuide.tsx` | Dev-only reference page | 5 |
| Shell: `app/(dashboard)/layout.tsx`, `AppSidebar.tsx`, `AppHeader.tsx`, `app/(auth)/login/page.tsx`, `LoginForm.tsx` | Navigation, header, login | 5 |
| Contract Detail: `ContractDetailView.tsx`, `InstallmentTable.tsx`, `CreditPanel.tsx`, `ApplyCreditDialog.tsx`, `SettlementDialog.tsx`, `WriteOffDialog.tsx`, `PenaltyAdjustmentDialog.tsx`, `ActivateContractButton.tsx` | Detail layout and its dialogs | 6 |
| Payments: `ContractPaymentsPanel.tsx`, `PaymentHistoryTable.tsx`, `VoidPaymentDialog.tsx`, `RecordPaymentView.tsx`, `RecordPaymentForm.tsx`, `PaymentResult.tsx` | Pembayaran tab and record-payment page | 7 |
| `ContractListView.tsx`, `CreateContractForm.tsx`, `StatementView.tsx` | List, create form, statement | 8 |
| `OutstandingReportView.tsx`, `AgingReportView.tsx`, `AgingContractTable.tsx` | Reports | 9 |
| `docs/adr/ADR-028-konsol-design-standard.md`, `docs/06_FRONTEND_SPEC.md`, `docs/tasks.md`, `docs/PROGRESS.md` | Documentation and close-out | 10 |

---

### Task 1: Tokens, font and contrast proof

**Files:**
- Create: `lib/designTokens.ts`, `lib/designTokens.test.ts`
- Modify: `app/globals.css`, `app/layout.tsx`

**Interfaces:**
- Produces: `TOKENS: Record<TokenName, \`#${string}\`>`; `contrastRatio(foreground: string, background: string): number`
  (WCAG 2.x relative luminance, hex input); `CONTRAST_PAIRS: { name: string; fg: TokenName; bg: TokenName; min: 3 | 4.5 }[]`.
  CSS custom properties named `--<token-name>` in `:root` for every `TokenName`, and Tailwind colour utilities for
  them via `@theme inline` (`bg-surface-sunken`, `text-tone-success`, `bg-tint-danger`, `bg-row-hover`,
  `bg-row-selected`, `text-disabled-foreground`, …).
- `TokenName` set (values from spec §4.2 to §4.4; shadcn names keep their meaning): `background #F4F6F8`,
  `foreground #18212B`, `card #FFFFFF`, `card-foreground #18212B`, `popover #FFFFFF`, `popover-foreground #18212B`,
  `primary #2346D6`, `primary-foreground #FFFFFF`, `secondary #EEF1F4`, `secondary-foreground #18212B`,
  `muted #EEF1F4`, `muted-foreground #636F7B`, `accent #F7F9FB`, `accent-foreground #18212B`,
  `destructive #C2361B`, `border #DDE2E7`, `input #7D8996`, `ring #2346D6`, `surface-sunken #FAFBFC`,
  `row-hover #F7F9FB`, `row-selected #EEF2FD`, `disabled-foreground #66727F`, `disabled-surface #F4F6F8`,
  `disabled-border #DDE2E7`, `sidebar #16202C`, `sidebar-foreground #A8B3C0`, `sidebar-muted #8593A3`,
  `sidebar-accent #26344A`, `sidebar-accent-foreground #FFFFFF`, `sidebar-hover #1D2938`, `sidebar-border #26344A`,
  `sidebar-ring #A8B3C0` (amended after review: cobalt was 2.29:1 on the sidebar), `tone-success #1E7F4F`, `tone-success-on-tint #17683F`, `tint-success #E3F3EA`,
  `tone-warning #975A00`, `tint-warning #FBF1DF`, `tone-danger #C2361B`, `tint-danger #FDF3F1`,
  `tone-resolved #1F6B7A`, `tint-resolved #E3F0F2`, `tone-neutral #636F7B`, `tint-neutral #EEF1F4`.
  (`tone-resolved` is this plan's pick for the spec's "builder picks" slot: 6.10:1 on white, 5.23:1 on its tint.)

- [ ] **Step 1: Write the failing test** `lib/designTokens.test.ts`

```ts
it.each(CONTRAST_PAIRS)("$name meets $min:1", ({ fg, bg, min }) => {
  expect(contrastRatio(TOKENS[fg], TOKENS[bg])).toBeGreaterThanOrEqual(min);
});
it("computes the WCAG ratio", () => {
  expect(contrastRatio("#000000", "#FFFFFF")).toBeCloseTo(21, 1);
  expect(contrastRatio("#636F7B", "#EEF1F4")).toBeCloseTo(4.53, 2);
});
it("matches every :root value in globals.css", () => {
  const css = readFileSync(resolve(__dirname, "../app/globals.css"), "utf8");
  const root = css.slice(css.indexOf(":root"), css.indexOf("}", css.indexOf(":root")));
  for (const [name, hex] of Object.entries(TOKENS)) {
    expect(root).toMatch(new RegExp(`--${name}:\\s*${hex};`, "i"));
  }
});
it("has no dark theme", () => {
  expect(readFileSync(resolve(__dirname, "../app/globals.css"), "utf8")).not.toMatch(/^\.dark\s*\{/m);
});
```

`CONTRAST_PAIRS` must contain at least the spec's measured pairs: `muted-foreground` on `card`, `background`,
`surface-sunken`, `tint-neutral`, `row-hover`, `row-selected`, `tint-danger` (4.5); `tone-neutral` on
`tint-neutral` (4.5); `tone-success-on-tint`/`tint-success`, `tone-warning`/`tint-warning`,
`tone-danger`/`tint-danger`, `tone-resolved`/`tint-resolved`, and each `tone-*` on `card` (4.5);
`primary-foreground`/`primary`, `sidebar-foreground`/`sidebar`, `sidebar-muted`/`sidebar`,
`sidebar-accent-foreground`/`sidebar-accent`, `disabled-foreground`/`disabled-surface` (4.5); `input`/`card`,
`primary` on `card`, `tint-danger`, `row-selected` (3, the outline and focus ring).

- [ ] **Step 2: Run it to verify it fails** — `npx vitest run lib/designTokens.test.ts`. Expected: FAIL, module
  not found.
- [ ] **Step 3: Implement** `lib/designTokens.ts`; rewrite `:root` in `app/globals.css` to exactly the token set
  (hex), map them in `@theme inline` (existing shadcn mappings stay; new tokens get `--color-*` entries), delete
  the `.dark` block and the `@custom-variant dark (&:is(.dark *));` line, set `--radius: 0.375rem` (6px panels; controls use
  `--radius-md`, labels `--radius-sm`). Add base rules: `body` 14px/20px; `:focus-visible` 2px `--ring` outline
  with 2px offset on every interactive element; `font-variant-numeric: tabular-nums` utility class `.num`.
  Add the row-layering rules (spec §4.4) under `@layer components`, keyed on attributes Task 3 produces:
  `tr[data-tone] > td:first-child` draws a 3px inset left bar in `var(--tone-<tone>)`;
  `tr[data-tint="danger"]` background `--tint-danger`; `tr[data-highlighted="true"]:not([data-tint])` background
  `--row-selected`; `tr:not([data-highlighted="true"]):not([data-tint]):hover` background `--row-hover`. The
  selection outline is drawn with cell box-shadows so it never covers the edge: every cell of a highlighted row
  gets `inset 0 2px 0 var(--primary), inset 0 -2px 0 var(--primary)`; the last cell adds `inset -2px 0 0`; the
  first cell lists `inset 2px 0 0 var(--primary)` first, then the tone bar widened to `inset 5px 0 0` so 3px of it
  stays visible inside the outline.
- [ ] **Step 4:** In `app/layout.tsx` replace `Geist` with `Atkinson_Hyperlegible_Next({ subsets: ["latin"],
  weight: ["400", "700"], variable: "--font-sans" })`.
- [ ] **Step 5: Verify** — `npx vitest run lib/designTokens.test.ts` PASS; `npm run lint`, `npm run typecheck`,
  `npm test` (all existing tests still pass), `npm run build` succeeds.
- [ ] **Step 6: Commit** — `feat(t48): Konsol tokens, font and contrast proof`.

### Task 2: Primitives

**Files:** Modify `components/ui/button.tsx`, `input.tsx`, `textarea.tsx`, `select.tsx`, `label.tsx`, `table.tsx`,
`tabs.tsx`, `card.tsx`, `dialog.tsx`, `alert.tsx`, `badge.tsx`, `dropdown-menu.tsx`, `skeleton.tsx`, `sonner.tsx`.

**Interfaces:**
- Consumes: Task 1 tokens. Produces: unchanged component APIs (props, `data-slot`, `data-variant`), restyled.

No behaviour exists to test first here; the existing suite is the regression proof and the style guide (Task 5)
is the visual proof.

- [ ] **Step 1: Restyle** to spec §4.3/§4.4. Pinned values: button heights `default` 36px (forms, dialogs),
  `sm` 30px (page and row actions), `xs` 24px; control radius `--radius-md`; inputs/select/textarea 36px tall with
  `border-input`, `aria-invalid` → `border-destructive` plus 1px `--destructive` ring; every variant's disabled
  state is the same neutral look: `disabled:bg-disabled-surface disabled:text-disabled-foreground
  disabled:border-disabled-border disabled:opacity-100 disabled:cursor-not-allowed` and no hover change (remove
  `opacity-50` and `pointer-events-none` wherever they produce the disabled look). `destructive` variant: solid
  `bg-destructive text-white` (`#FFFFFF` on `#C2361B` is 5.47:1). Table: header row
  `bg-surface-sunken`, header cells 12px bold `text-muted-foreground`, body cells 13px with `px-2 py-1.5`,
  `TableHead` inherits `text-right` when given; the table container keeps `overflow-x-auto`. Tabs: underline style,
  active `text-primary` with a 2px `--primary` bottom bar. Card: 6px radius, `border`, no shadow. Dialog and
  dropdown: 6px radius, one shadow `0 8px 24px rgb(22 32 44 / 0.16)`, dialog padding 20px. Badge: 4px radius,
  12px bold. Remove every `dark:` class from these files.
- [ ] **Step 2: Verify** — lint, typecheck, `npm test`: all pass with no test edits.
- [ ] **Step 3: Commit** — `feat(t48): restyle primitives with Konsol states`.

### Task 3: Status indicator

**Files:**
- Create: `components/shared/StatusIndicator.tsx`, `components/shared/StatusIndicator.test.tsx`
- Modify: `components/contracts/ContractStatusBadge.tsx`

**Interfaces:**
- Produces: `type StatusTone = "success" | "warning" | "danger" | "resolved" | "neutral"`;
  `statusTone(status: string | null | undefined): StatusTone`; `StatusLabel({ status }: { status: string | null | undefined })`
  renders the status text exactly (or `EMPTY_VALUE` when null/undefined/empty) in a tinted label with
  `data-tone`; `statusRowAttributes(status: string | null | undefined): { "data-tone": StatusTone; "data-tint"?: "danger" }`
  (`data-tint` only for `OVERDUE`); `ContractStatusBadge`, `InstallmentStatusBadge`, `PaymentStatusBadge` keep
  their names and props and render `StatusLabel`. WRITTEN_OFF keeps `line-through`.

- [ ] **Step 1: Write the failing tests**

```ts
it.each([
  ["DRAFT", "neutral"], ["ACTIVE", "success"], ["CLOSED", "resolved"], ["TERMINATED", "neutral"],
  ["PENDING", "neutral"], ["PARTIALLY_PAID", "warning"], ["PAID", "success"], ["OVERDUE", "danger"],
  ["SETTLED", "resolved"], ["WRITTEN_OFF", "neutral"], ["POSTED", "neutral"], ["VOIDED", "danger"],
])("%s maps to %s", (status, tone) => expect(statusTone(status)).toBe(tone));

it("falls back to neutral and shows an unknown status exactly as received", () => {
  render(<StatusLabel status="RESTRUCTURED_X" />);
  const label = screen.getByText("RESTRUCTURED_X");
  expect(label).toHaveAttribute("data-tone", "neutral");
});
it("never renders an empty label", () => {
  render(<StatusLabel status={null} />);
  expect(screen.getByText("–")).toHaveAttribute("data-tone", "neutral");
});
it("tints only overdue rows", () => {
  expect(statusRowAttributes("OVERDUE")).toEqual({ "data-tone": "danger", "data-tint": "danger" });
  expect(statusRowAttributes("VOIDED")).toEqual({ "data-tone": "danger" });
  expect(statusRowAttributes("SOMETHING_NEW")).toEqual({ "data-tone": "neutral" });
});
it("keeps the domain text and the strike-through", () => {
  render(<InstallmentStatusBadge status="WRITTEN_OFF" />);
  expect(screen.getByText("WRITTEN_OFF")).toHaveClass("line-through");
});
```

- [ ] **Step 2: Run** `npx vitest run components/shared/StatusIndicator.test.tsx`. Expected: FAIL, module not found.
- [ ] **Step 3: Implement** the mapping as a `Record<string, StatusTone>` lookup with `?? "neutral"`; label classes
  `bg-tint-<tone> text-tone-<tone>` except success uses `text-tone-success-on-tint`. Replace the three style maps
  in `ContractStatusBadge.tsx` with delegation; drop its `font-mono`.
- [ ] **Step 4: Verify** — the new test passes; lint, typecheck, `npm test` all pass.
- [ ] **Step 5: Commit** — `feat(t48): one status mapping with a neutral fallback`.

### Task 4: Summary strip, page header, empty panel

**Files:**
- Create: `components/shared/SummaryStrip.tsx` (+ `.test.tsx`), `components/shared/PageHeader.tsx`,
  `components/shared/EmptyPanel.tsx` (+ `.test.tsx`)

**Interfaces:**
- Produces:
  - `interface SummaryItem { label: string; value: React.ReactNode; lines?: string[] }`;
    `SummaryStrip({ items, loading, skeletonCount, skeletonTestId }: { items: SummaryItem[]; loading?: boolean; skeletonCount?: number; skeletonTestId?: string })`.
    Each item renders `role="group"` with `aria-label={label}`, the label (12px muted), the value (16px bold
    `.num`, wraps, never truncates) and each line (12px muted). While `loading`, renders `skeletonCount`
    skeletons (default `items.length`) with `data-testid={skeletonTestId}`. Cells sit in one bordered white panel
    separated by vertical dividers, wrapping to more rows below `md`.
  - `PageHeader({ back, title, status, subtitle, actions }: { back?: React.ReactNode; title: React.ReactNode; status?: React.ReactNode; subtitle?: React.ReactNode; actions?: React.ReactNode })`:
    title as `h1` 18px bold, actions in a wrapping flex row aligned right from `md`.
  - `EmptyPanel({ message, action }: { message: React.ReactNode; action?: React.ReactNode })`: centred muted
    message, the action below it when given; no default text.

- [ ] **Step 1: Write the failing tests**

```ts
it("names each cell and shows its secondary lines", () => {
  render(<SummaryStrip items={[{ label: "NPL", value: "3,2%", lines: ["Rp 1.000 · 2 kontrak"] }]} />);
  const cell = screen.getByRole("group", { name: "NPL" });
  expect(within(cell).getByText("3,2%")).toBeInTheDocument();
  expect(within(cell).getByText("Rp 1.000 · 2 kontrak")).toBeInTheDocument();
});
it("renders one skeleton per cell while loading", () => {
  render(<SummaryStrip items={[]} loading skeletonCount={5} skeletonTestId="metric-skeleton" />);
  expect(screen.getAllByTestId("metric-skeleton")).toHaveLength(5);
});
it("shows only the message it is given", () => {
  const { container } = render(<EmptyPanel message="Belum ada pembayaran untuk kontrak ini." />);
  expect(container).toHaveTextContent(/^Belum ada pembayaran untuk kontrak ini\.$/);
});
```

- [ ] **Step 2: Run** both test files. Expected: FAIL, modules not found.
- [ ] **Step 3: Implement** the three components to the interfaces above.
- [ ] **Step 4: Verify** — new tests pass; lint, typecheck, `npm test`.
- [ ] **Step 5: Commit** — `feat(t48): summary strip, page header and empty panel`.

### Task 5: Style guide page and the app shell

**Files:**
- Create: `app/dev/styleguide/page.tsx`, `app/dev/styleguide/page.test.tsx`, `components/styleguide/StyleGuide.tsx`
- Modify: `app/(dashboard)/layout.tsx`, `components/shared/AppSidebar.tsx`, `components/shared/AppHeader.tsx`,
  `app/(auth)/login/page.tsx`, `components/auth/LoginForm.tsx`, `components/shared/LoadingSpinner.tsx`,
  `components/shared/ErrorAlert.tsx`, `components/shared/AccessDenied.tsx`, `components/shared/SpentKeyAlert.tsx`

**Interfaces:**
- Consumes: Tasks 1 to 4. Produces: `export default function StyleGuidePage()`, a server component that calls
  `notFound()` from `next/navigation` unless `process.env.NODE_ENV === "development"` (amended after review: test
  and unset also answer 404) and otherwise renders `<StyleGuide />` (client). The route sits outside `(dashboard)`, so it needs no session.

- [ ] **Step 1: Write the failing test** `app/dev/styleguide/page.test.tsx`

```ts
vi.mock("next/navigation", () => ({ notFound: vi.fn(() => { throw new Error("NEXT_NOT_FOUND"); }) }));
it("is not reachable in production", () => {
  vi.stubEnv("NODE_ENV", "production");
  expect(() => StyleGuidePage()).toThrow("NEXT_NOT_FOUND");
});
it.each(["test", ""])("is not reachable when NODE_ENV is %j", (value) => {
  vi.stubEnv("NODE_ENV", value);
  expect(() => StyleGuidePage()).toThrow("NEXT_NOT_FOUND");
});
it("renders in development", () => {
  vi.stubEnv("NODE_ENV", "development");
  render(StyleGuidePage());
  expect(screen.getByRole("heading", { level: 1 })).toBeInTheDocument();
});
```

- [ ] **Step 2: Run** it. Expected: FAIL, module not found.
- [ ] **Step 3: Implement** the page and `StyleGuide.tsx` with static data only (no hooks that fetch, no
  session). Sections, all built from the real components, in sentence-case new copy: type scale; token swatches
  with each `CONTRAST_PAIRS` ratio computed by `contrastRatio`; all 12 statuses plus `"SOMETHING_NEW"` as labels;
  buttons of every variant in default, forced-hover, `:focus-visible` demo, disabled and pending; input, select,
  textarea in default, invalid and disabled; a `SummaryStrip` with a `"99999999999999999.00"` amount; a dense
  table with a money column and the eight row combinations from spec §4.4 (plain, hover, selected, selected +
  hover, overdue, overdue + hover, overdue + selected, overdue + selected + hover) plus a focused row action in an
  overdue selected row. Force hover with a `data-force-hover` attribute the row CSS from Task 1 treats like
  `:hover` (add that selector there). Also loading, empty, error (`ErrorAlert` with a static `ApiError`), denied
  (`AccessDenied`), `SpentKeyAlert`, an unknown-outcome `Alert`, and a dialog opened by a button.
- [ ] **Step 4: Restyle the shell** — sidebar `bg-sidebar`, items `text-sidebar-foreground`, hover
  `bg-sidebar-hover`, active `bg-sidebar-accent text-sidebar-accent-foreground`, the "Laporan" group label
  `text-sidebar-muted` 12px; brand "Serfira" white bold; `md:flex` behaviour unchanged. Header white with bottom
  border. Dashboard `main`: `p-4 md:p-5`, keeps `overflow-x-hidden`. Login: one centred white panel (max 380px)
  on the canvas with the product name above the existing form. Shared alerts and `AccessDenied` move to tokens
  (danger tint for errors) with text unchanged.
- [ ] **Step 5: Verify** — the new test passes; lint, typecheck, `npm test`, `npm run build` (the build output
  lists `/dev/styleguide`; it answers 404 under `npm start`). Then `npm run dev`, open
  `http://localhost:3000/dev/styleguide` at 1280px and 375px wide, and check every section against spec §4.2 to
  §4.4, especially that the status edge stays visible inside every selection outline and that hover changes no
  selected or overdue row. Tabular-figure check (spec §4.1): the money column's digits must line up. If they do
  not, load `Atkinson_Hyperlegible_Mono({ subsets: ["latin"], weight: ["400", "700"], variable: "--font-num" })`
  in `app/layout.tsx` and make `.num` use `font-family: var(--font-num)`; record which way it went in the
  commit message.
- [ ] **Step 6: Commit** — `feat(t48): dev-only style guide and Konsol app shell`.

### Task 6: Contract Detail and its dialogs

**Files:** Modify `components/contracts/ContractDetailView.tsx` (+ its test, selectors only),
`InstallmentTable.tsx`, `CreditPanel.tsx`, `ApplyCreditDialog.tsx`, `SettlementDialog.tsx`, `WriteOffDialog.tsx`,
`PenaltyAdjustmentDialog.tsx`, `ActivateContractButton.tsx`.

**Interfaces:**
- Consumes: `PageHeader`, `SummaryStrip`, `EmptyPanel`, `statusRowAttributes`, `StatusLabel` (Tasks 3, 4).

- [ ] **Step 1: Write the failing tests** in `ContractDetailView.test.tsx` (reuse its `CONTRACT`, `mockApi`,
  `signInAs`):

```ts
it("moves the financing headline into the strip, each once", async () => {
  signInAs(["ADMIN_OPERASIONAL"]);
  renderWithQueryClient(<ContractDetailView contractId={CONTRACT.id} />);
  const strip = await screen.findByRole("group", { name: "Outstanding" });
  expect(within(strip).getByText("Rp 16.000.000")).toBeInTheDocument();
  for (const label of ["Plafon", "Tenor", "Bunga", "Tanggal efektif"]) {
    expect(screen.getByRole("group", { name: label })).toBeInTheDocument();
  }
  expect(screen.getAllByText("Outstanding")).toHaveLength(1);
  expect(screen.getByText("Harga aset")).toBeInTheDocument();
  expect(screen.getByText("Tanggal rencana")).toBeInTheDocument();
});
it("shows – in the strip for a draft's missing outstanding and start date", async () => {
  const draft = { ...CONTRACT, status: "DRAFT" as const, outstanding: null, start_date: null };
  vi.mocked(apiFetch).mockImplementation(async () => draft as never);
  signInAs(["ADMIN_OPERASIONAL"]);
  renderWithQueryClient(<ContractDetailView contractId={CONTRACT.id} />);
  expect(within(await screen.findByRole("group", { name: "Outstanding" })).getByText("–")).toBeInTheDocument();
  expect(within(screen.getByRole("group", { name: "Tanggal efektif" })).getByText("–")).toBeInTheDocument();
});
```

  and in `InstallmentTable.test.tsx`: an OVERDUE row has `data-tone="danger"` and `data-tint="danger"` and still
  shows the `OVERDUE` text; a PAID row has `data-tone="success"` and no `data-tint`.
- [ ] **Step 2: Run** both files. Expected: the new cases FAIL (no group "Outstanding"; no `data-tone`).
- [ ] **Step 3: Implement** spec §4.7: `PageHeader` with the existing "Daftar kontrak" back link, contract number
  (drop `font-mono`; `.num`), `ContractStatusBadge`, customer name, and the existing actions in their existing
  order and gating, Catat Pembayaran the only `default` (cobalt) button; the strip with Outstanding, Plafon,
  Tenor, Bunga, Tanggal efektif using today's exact value rendering (`MoneyDisplay`, "`{n}` bulan",
  "`{rate}`% / bulan · `{scheme}`", `DateDisplay`); body `grid min-[1440px]:grid-cols-[minmax(0,1fr)_300px] gap-3` with the
  tabs left and Nasabah, Aset, Pembiayaan (Harga aset, Uang muka, Tanggal rencana) stacked right from 1440px; below
  that the panels sit under the tabs, three across from 1200px (`min-[1200px]:grid-cols-3`) and stacked under
  1200px, each fact list one column (amended after review; it was `lg`, which pushed the schedule into a
  horizontal scroll at 1280px). `InstallmentTable` rows spread `statusRowAttributes(installment.status)`, money cells `.num`
  right-aligned, the empty state through `EmptyPanel` with its existing text. `CreditPanel`: its applications
  table gets the dense table treatment and its empty text goes through `EmptyPanel` unchanged. Dialogs: tokens only (danger
  button for destructive confirms, alerts unchanged in text and prominence).
- [ ] **Step 4: Verify** — new cases pass; the rest of the suite passes with at most selector edits; lint,
  typecheck.
- [ ] **Step 5: Commit** — `feat(t48): Konsol contract detail`.

### Task 7: Pembayaran tab and record payment

**Files:** Modify `components/payments/PaymentHistoryTable.tsx` (+ test), `ContractPaymentsPanel.tsx`,
`VoidPaymentDialog.tsx`, `RecordPaymentView.tsx`, `RecordPaymentForm.tsx`, `PaymentResult.tsx`.

- [ ] **Step 1: Write the failing test** in `PaymentHistoryTable.test.tsx`: render a VOIDED payment with
  `highlightId` equal to its id; its row has `data-highlighted="true"`, `data-tone="danger"`, shows `VOIDED`, and
  no longer carries the old amber classes (`expect(row.className).not.toMatch(/amber/)`).
- [ ] **Step 2: Run** it. Expected: FAIL (no `data-tone`, amber classes present).
- [ ] **Step 3: Implement** — rows spread `statusRowAttributes(payment.status)`; drop the amber highlight classes
  (the Task 1 CSS draws selection from `data-highlighted`); the voided strike-through and muted amounts stay;
  "Batalkan" uses a ghost button in `text-destructive`; empty state via `EmptyPanel` with its existing text.
  Record-payment page: `PageHeader`, the form in one panel with §4.3 form spacing, one primary submit;
  `PaymentResult` and the void dialog on tokens, text unchanged.
- [ ] **Step 4: Verify** — lint, typecheck, `npm test`.
- [ ] **Step 5: Commit** — `feat(t48): Konsol payments`.

### Task 8: Contract list, create contract, statement

**Files:** Modify `components/contracts/ContractListView.tsx` (+ test, selectors only), `CreateContractForm.tsx`,
`StatementView.tsx` (+ test, selectors only).

- [ ] **Step 1: Write the failing test** in `ContractListView.test.tsx`: each contract row carries
  `data-tone` from its status (an ACTIVE row `"success"`), and the status text is still shown.
- [ ] **Step 2: Run** it. Expected: FAIL.
- [ ] **Step 3: Implement** — list: `PageHeader` with the existing create action, filters in one compact row,
  rows spread `statusRowAttributes`, contract numbers `.num` without `font-mono`, money right-aligned, empty
  state via `EmptyPanel`, pagination restyled, row navigation unchanged. Create form: panels with section
  titles, §4.3 spacing, one primary submit. Statement: `PageHeader`, debit and credit columns right-aligned as
  received, empty state via `EmptyPanel`.
- [ ] **Step 4: Verify** — lint, typecheck, `npm test`.
- [ ] **Step 5: Commit** — `feat(t48): Konsol contract list, create form and statement`.

### Task 9: Reports

**Files:** Modify `components/reports/OutstandingReportView.tsx` (+ test, selectors only), `AgingReportView.tsx`,
`AgingContractTable.tsx` (+ `AgingReportView.test.tsx` selectors only).

- [ ] **Step 1: Write the failing test** in `AgingReportView.test.tsx`: the row named "Total portofolio" has
  `data-summary="true"` and is the first body row.
- [ ] **Step 2: Run** it. Expected: FAIL (no `data-summary`).
- [ ] **Step 3: Implement** — Outstanding: replace `MetricCard`/grid with one `SummaryStrip` of the same five items,
  each item's `label`, `value` and `lines` exactly as `MetricCards` builds them today, loading via
  `skeletonCount={5} skeletonTestId="metric-skeleton"`; the existing tests that find groups by name and count five
  skeletons pass unchanged. Aging: no strip; the total row gets `data-summary="true"`, `bg-surface-sunken` and bold
  values; NPL badge becomes the danger label style; tables `.num`; empty state via `EmptyPanel`. Both pages use
  `PageHeader` with their existing titles and subtitles.
- [ ] **Step 4: Verify** — lint, typecheck, `npm test`.
- [ ] **Step 5: Commit** — `feat(t48): Konsol reports`.

### Task 10: Documentation, visual check and close-out

**Files:** Create `docs/adr/ADR-028-konsol-design-standard.md`. Modify `docs/06_FRONTEND_SPEC.md`,
`docs/tasks.md`, `docs/PROGRESS.md`.

- [ ] **Step 1: ADR-028** (confirm the number is still free; else next free) in the house format (Status,
  Date, Deciders, Relates to; Context, Decision, Alternatives, Consequences): spec §4.10's content, the token
  tables, the five boundaries, the accessibility targets with the one disabled-border exception, and the pointer
  to `/dev/styleguide`.
- [ ] **Step 2: FE spec** — the philosophy line, a new §3.6 "Konsol design standard" convention section (tokens,
  patterns, row layering, states, responsive rule, link to ADR-028), §2.4 for the strip and rail, §1.1's UI row,
  and §5's "Custom design system / branding" line removed.
- [ ] **Step 3: Visual check** — run the stack with the demo profile and demo data (the T34 demo script), sign in
  as each demo role, and check all eight pages and their dialogs at 1280px and 375px: every status, a disabled
  write, an unknown-outcome alert (stub the network offline to force one), the access-denied page, empty
  results, and the 17-digit amount in the style guide. Record what was checked in the T48 note. If the backend
  cannot run here, say so in the note and in the hand-off; do not mark the check done.
- [ ] **Step 4: Close T48** in `docs/tasks.md` (Status DONE, implementation note with test counts, Completed Work
  row) and `docs/PROGRESS.md` (Indonesian tick, as T40 did). Add under Future / Deferred Work a proposed story
  "Contract summary fields in the API" (overdue installment count, paid and total installment counts, next due
  date, arrears amount) so the strip can show them later; proposed only.
- [ ] **Step 5: Final gate** — `npm run lint`, `npm run typecheck`, `npm test`, `npm run build`, and `git diff
  serfira/main --stat -- ':!frontend' ':!docs'` shows nothing (no backend change).
- [ ] **Step 6: Commit** — `docs(t48): ADR-028, FE spec amendments and close T48`.
