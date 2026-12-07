# T48 Design Foundation: "Konsol" Design

- **Date:** 2026-12-07
- **Task:** T48 (`docs/tasks.md`), Sprint 10
- **Status:** Draft, awaiting owner approval
- **Decided with the owner:** direction B "Konsol" (mockup comparison of three directions on Contract Detail),
  the owner's review refinements and five boundaries, approach B (tokens, then shared components, then a page
  sweep, plus a development-only style guide page).
- **Authority:** this document is the complete spec. The brainstorming mockup was a direction comparison and is
  not a reference; where they differ (for example its "Hapus Buku" label), this document wins.

---

## 1. Intent

Serfira's frontend is still the stock shadcn/ui neutral theme (grey primary, Geist, default radius). The FE
spec's philosophy line says "use shadcn/ui as-is, no custom design system", and §5 defers "Custom design
system / branding". T48 replaces that with one documented standard that every existing page follows and that
later screens build on.

The standard is **Konsol**: a dense, calm working tool for operations staff who open many contracts a day.
The aim is speed and certainty when reading money, identifiers and statuses, not decoration.

**Who it serves:** the three roles (ADMIN_OPERASIONAL, FINANCE, MANAJEMEN) working through contracts,
payments and reports, usually on a laptop or desktop.

**What success looks like:** every page reads as one product; a status, an amount, a disabled write or an
unknown-outcome notice is as clear as or clearer than today; the standard is written down (ADR + FE spec) and
visible in one place (the style guide page) so later screens follow it without guessing.

---

## 2. Goals, non-goals, anti-goals

**Goals**
1. One token set (colour, type, spacing, radius, state styles) in `app/globals.css`, replacing the stock theme.
2. The `components/ui` primitives restyled once, with explicit hover, focus, selected, disabled and invalid
   states.
3. A small set of shared pattern components that pages compose instead of styling themselves.
4. All eight pages moved onto the tokens and patterns: `/login`, `/contracts`, `/contracts/new`,
   `/contracts/[id]`, `/contracts/[id]/payments/new`, `/contracts/[id]/statement`, `/reports/aging`,
   `/reports/outstanding`, plus every dialog they open.
5. A development-only style guide page showing every pattern in every state.
6. An ADR recording the decision, and the FE spec amended (philosophy line, §3 conventions, §5 deferral).

**Non-goals**
- Dark mode. The `.dark` token block is unused today (nothing toggles it); T48 removes it rather than
  maintaining two palettes. A future dark mode is a new task.
- A mobile navigation. The sidebar is `hidden md:flex` today and stays that way; small screens keep their
  current behaviour, restyled.
- New summary figures that need backend support (see §4.7).
- Translating domain status labels. PAID, OVERDUE, ACTIVE, etc. stay as the API's terms.
- Storybook or any other new tooling dependency.

**Anti-goals (a failure even if it "works")**
- Any behaviour change: routing, data fetching, validation, idempotency keys, RBAC gating, dialog flow,
  or focus return. Tests may change only in markup selectors.
- Any change to existing visible copy: button labels, titles, table headers, field labels, messages and their
  capitalisation stay exactly as they are (for example "Write-off", "Catat Pembayaran", "Jatuh Tempo",
  "Total Outstanding"). The only new text is the style guide page's own.
- Any new frontend financial calculation, including counts or selections aggregated from schedule rows.
- A restyle that hides or weakens a state cue: status labels, the overdue tint, disabled writes, the
  "Lanjutkan…" resume buttons, unknown-outcome and spent-key alerts, `ErrorAlert`, `AccessDenied`.
- Colour as the only carrier of meaning anywhere.
- Pages styled one by one with ad-hoc classes where a shared component or token exists.

---

## 3. Constraints

The owner's five boundaries, verbatim in intent:

1. T48 changes presentation, not business behaviour.
2. Existing API contracts and domain statuses remain unchanged.
3. No new frontend financial calculations.
4. Summary figures come only from API-provided values. Do not aggregate schedule rows in the frontend. A figure
   the API does not provide is omitted, not derived.
5. All pages share the same design tokens and reusable components.

Plus the standing project rules:

- Money stays an exact decimal string end to end (ADR-024). Display goes through `lib/format.ts`
  (`formatMoney`, whole rupiah, half away from zero); validation and arithmetic through `lib/decimal.ts`. T48
  does not change either module's behaviour.
- Authorization stays server-side; frontend gating only hides or disables (FE §3.5).
- Stack is fixed: Next.js 16.4.6, React 19, Tailwind 4, shadcn/ui on `radix-ui`, `next/font/google`.
- Acceptance (from T48): the existing frontend suite passes, changing only markup selectors; each page is
  visually checked with the demo data against its states, not only its default view.

---

## 4. Decisions

### 4.1 Typography

- **Family:** Atkinson Hyperlegible Next, loaded with `next/font/google` in `app/layout.tsx` as the
  `--font-sans` variable, replacing Geist. The export is `Atkinson_Hyperlegible_Next` (weights 200 to 800 or
  `variable`; T48 loads 400 and 700 only, so no other weight class (`font-medium`, `font-semibold`, …) is used; a
  test scans the components for them). Confirmed on 2026-12-07 in the installed Next 16.4.6
  (`next/dist/compiled/@next/font/dist/google/index.d.ts`). The family was designed to keep similar glyphs
  apart (0/O, 1/l/I, 5/S, 8/B), which matters for NIK, plate numbers, contract numbers and amounts.
- **Tabular figures** on every number column, amount, NIK, phone, contract number and date
  (`font-variant-numeric: tabular-nums`). The builder must confirm the chosen face actually ships tabular
  figures; the style guide's money column is the check. If it does not, number cells use **Atkinson
  Hyperlegible Mono** (export `Atkinson_Hyperlegible_Mono`, same design family, also confirmed) instead. The contract number and NIK stop using the generic
  monospace stack they use today.
- **Scale:**

  | Role | Size / line height | Weight |
  |---|---|---|
  | Page title (`h1`) | 18px / 24px | bold |
  | Section title | 14px / 20px | bold |
  | UI baseline (body, forms, dialogs, buttons) | 14px / 20px | regular |
  | Dense table cells | 13px / 18px | regular |
  | Table headers, field labels, secondary text, status labels | 12px / 16px | bold for headers and status, regular otherwise |
  | Summary strip value | 16px / 22px | bold |

  Nothing smaller than 12px. Capitalisation:
  - The no-all-caps rule means no CSS case transforms (`uppercase`, `text-transform`) and no all-caps in text
    newly written for T48 (the style guide page), which uses sentence case.
  - Existing copy keeps its current wording and capitalisation (§2).
  - Status labels and every other API-provided value render exactly as the API sends them, so `PAID`,
    `OVERDUE`, `ACTIVE` and the rest stay in capitals. That is the data, not a style.

### 4.2 Colour

Light theme only. Values are the mockup's, corrected wherever they failed contrast. Ratios below were
measured with the WCAG 2.x relative-luminance formula on 2026-12-07. The builder may express the values as
OKLCH in the CSS variables but must keep the measured contrast.

| Token (role) | Value | Use |
|---|---|---|
| `background` (canvas) | `#F4F6F8` | page background |
| `card` / `popover` (surface) | `#FFFFFF` | panels, tables, dialogs, menus |
| `surface-sunken` | `#FAFBFC` | table header row, strip background where needed |
| `foreground` (ink) | `#18212B` | primary text |
| `muted-foreground` | `#636F7B` | secondary text, labels, and the neutral status text (one value; see below) |
| `border` | `#DDE2E7` | panel and table dividers (decorative) |
| `input` (control border) | `#7D8996` | input, select and textarea borders (3.56:1, meets the 3:1 UI rule) |
| `primary` (cobalt) | `#2346D6`, text `#FFFFFF` | primary actions, active tab, links, focus ring (7.20:1) |
| `primary-hover` | `#3959DA`, text `#FFFFFF` | primary button on hover: cobalt at 90% over white (5.81:1) |
| `destructive` / `destructive-foreground` | `#C2361B` / `#FFFFFF` | danger button (5.47:1) |
| `destructive-hover` | `#C84A32`, text `#FFFFFF` | danger button on hover: the danger red at 90% over white (4.69:1) |
| `sidebar` | `#16202C` | navigation rail |
| `sidebar-foreground` | `#A8B3C0` | inactive nav items (7.73:1) |
| `sidebar-muted` | `#8593A3` | nav group labels (5.25:1) |
| `sidebar-accent` | `#26344A`, text `#FFFFFF` | active nav item (12.56:1) |
| `sidebar-ring` | `#A8B3C0` | focus outline on the dark sidebar (7.73:1; cobalt is only 2.29:1 there) |

**Semantic colours** (each a text colour plus a tint for backgrounds; text on its tint is at least 4.5:1):

| Meaning | Text | Tint | Statuses |
|---|---|---|---|
| Success | `#17683F` (on tint), `#1E7F4F` (on white) | `#E3F3EA` | ACTIVE, PAID |
| Warning | `#975A00` | `#FBF1DF` | PARTIALLY_PAID |
| Danger | `#C2361B` | `#FDF3F1` | OVERDUE, VOIDED; errors; destructive actions |
| Resolved | the builder picks a slate-teal distinct from cobalt, ≥ 4.5:1 on white and on its tint | its tint | CLOSED, SETTLED |
| Neutral | `#636F7B` | `#EEF1F4` | DRAFT, PENDING, POSTED, TERMINATED, WRITTEN_OFF (keeps its strike-through) |

`#636F7B` (muted and neutral text) on every surface it is used on: white 5.13:1, canvas `#F4F6F8` 4.74:1,
sunken `#FAFBFC` 4.96:1, neutral tint `#EEF1F4` 4.53:1, row hover `#F7F9FB` 4.86:1, selected tint `#EEF2FD`
4.59:1, danger tint `#FDF3F1` 4.71:1. It is never placed on the success or warning tints, where it would fall
below 4.5:1 (status labels on those tints use their own semantic text colour).

Rules: cobalt is reserved for actions, links, the active tab and focus, never for a status. Red is reserved for
overdue, voided, errors and destructive actions. Every status is shown as its text label; colour is
reinforcement only.

**Status mapping, exhaustive.** Every status the frontend types declare today (`types/contract.ts`,
`types/payment.ts`) has an explicit entry:

| Family | Status | Semantic |
|---|---|---|
| Contract | DRAFT | Neutral |
| Contract | ACTIVE | Success |
| Contract | CLOSED | Resolved |
| Contract | TERMINATED | Neutral |
| Installment | PENDING | Neutral |
| Installment | PARTIALLY_PAID | Warning |
| Installment | PAID | Success |
| Installment | OVERDUE | Danger, plus the danger row tint |
| Installment | SETTLED | Resolved |
| Installment | WRITTEN_OFF | Neutral, with strike-through |
| Payment | POSTED | Neutral |
| Payment | VOIDED | Danger |

Any value without an entry (a status the API adds later, or an unexpected string at runtime) renders with the
Neutral presentation and its text exactly as received. A missing entry never throws, never renders an empty
label, and never hides the row or the status. No status is renamed, translated or merged. The settlement
quote's `status` is not shown as a status indicator today and stays out of this mapping.

### 4.3 Spacing, radius, elevation

- 4px base unit. Page padding 16px (mobile) / 20px (≥ md). Gap between panels 12px.
- Tables: cell padding 6px × 8px, which gives rows of about 32px. Forms and dialogs get more room: 36px
  controls, 16px between fields, 20px dialog padding. This is the owner's "compact, but forms breathe".
- Radius: panels and dialogs 6px, controls 5px, status labels 4px. One `--radius` base with derived steps, as
  today.
- No shadows on panels; borders separate surfaces. Dialogs and menus keep one subtle shadow so they read as
  above the page.

### 4.4 Interaction states

Defined once in the primitives and the table pattern, shown in the style guide:

| State | Treatment |
|---|---|
| Hover (rows, buttons, nav) | a background step: rows `#F7F9FB`, nav `#1D2938`, primary button `primary-hover`, danger button `destructive-hover`; for rows see the layering rules below |
| Focus | `:focus-visible` 2px cobalt ring with 2px offset on every interactive element, including table row actions and tabs; never removed |
| Expanded row | a parent row whose detail lines are open (the Pembayaran tab's allocation lines) keeps the row-hover background `#F7F9FB` while open; the detail row below keeps its own sunken treatment |
| Selected / highlighted row | a 2px cobalt outline around the row, plus the selected tint `#EEF2FD` when the row has no status tint (used by the Pembayaran tab's `highlightId`). Never a left bar |
| Disabled | text `#66727F` on the control's own canvas fill `#F4F6F8` (4.53:1), border `#DDE2E7`, no cobalt or red fill in any button variant, no hover change, `cursor: not-allowed`; still visible, never hidden by the restyle |
| Invalid (form field) | danger border and the existing inline message below the field |
| Pending submit | existing spinner-in-button behaviour, restyled |

**Row state layering.** A table row can carry a status edge, a status tint (OVERDUE), selection and hover at
once. They stack in fixed layers and never replace each other:

1. **Status edge** (left 3px bar in the status's semantic colour): always drawn at full width when the row has
   one. Nothing else uses or covers the left edge; the selection outline sits around it, not over it.
2. **Row background**, one value by priority: status tint (OVERDUE's danger tint) > selected tint > expanded >
   hover > plain surface. A selected overdue row keeps the danger tint.
3. **Selection outline**: 2px cobalt around the whole row, on top of whatever background layer 2 chose
   (contrast 6.60:1 on the danger tint, 6.43:1 on the selected tint, 7.20:1 on white).
4. **Hover**: changes the background only on a plain row. On a selected, tinted or expanded row hover changes
   nothing, so it can never hide those cues.
5. **Status label** in the row: always present and unchanged by any of the above.

Focus rings on row actions are independent of these layers and sit on the action, not the row.

Disabled controls carry their own fill, so their text contrast holds whatever row or panel they sit in. They
read as inactive through the grey fill, the light border, the missing accent colour and the absent hover,
never through low-contrast text alone.

### 4.5 Shared pattern components

New or reworked under `components/shared/` (names are the builder's call; these are the responsibilities):

- **Status indicator.** Replaces the three badge maps in `ContractStatusBadge.tsx` with one mapping from
  every status to a semantic colour, and two presentations. **Label**: the status term in a small tinted label,
  for headers and lists. **Row edge**: a 3px left bar on the row's first cell, plus the danger tint for
  OVERDUE rows. The label always appears in tables too; the edge never stands alone.
- **Summary strip.** A row of metric cells, values from props only. Each cell has a label, a value, and an
  optional secondary line (for context such as a count, a period or a note). Each cell is a `role="group"`
  named by its label, so screen readers and tests find it by name. It has no knowledge of schedules or rows,
  so it cannot aggregate. Wraps to more rows on narrow screens; every cell draws its own dividers so wrapped rows
  are divided like the first. A value stays whole when it fits a full strip line (a wide value moves its cell
  to its own line) and wraps rather than clips when it is wider than the strip (narrow phones, enlarged text). Its loading state is one skeleton per cell.
- **Page header.** Back link or breadcrumb, title, status label, secondary text, and an action area that wraps.
- **Data table.** The dense table treatment: header row, numeric alignment, row hover, highlighted row, edge
  indicator, and a horizontal scroll container (see §4.8).
- **State panels.** Loading (skeleton rows for tables, the existing spinner elsewhere), empty, error (the
  existing `ErrorAlert`, restyled), and permission-denied (the existing `AccessDenied`, restyled). Same look on
  every page. The empty panel is structure only: a message slot and an optional action slot. Each page passes
  in the empty-state text and action it shows today, exactly as they are. T48 writes no new empty-state copy
  and adds no new actions; a page that has no empty-state action today gets none.

Existing shared components (`MoneyDisplay`, `DateDisplay`, `ErrorAlert`, `SpentKeyAlert`, `LoadingSpinner`,
`AccessDenied`, `AppSidebar`, `AppHeader`) keep their APIs and behaviour; only their styling changes.

### 4.6 Money and number presentation

- Every amount renders through `MoneyDisplay` / `formatMoney`: `Rp 1.573.333`, whole rupiah, `id-ID`
  grouping. No page formats money itself.
- Amounts are right-aligned in tables and in summary strips' value cells; tables right-align their numeric
  headers to match.
- Negative amounts: none of today's screens receives one (the statement shows literal debit and credit
  columns). If one arrives, it renders as `formatMoney` produces it (a leading minus); T48 adds no special
  styling.
- Exact (unrounded) amounts stay where they are today: inputs, and messages that quote a limit, such as the
  penalty dialog's "maksimal 3146.66". T48 does not change them.
- `–` (`EMPTY_VALUE`) for absent values, as today.

### 4.7 Contract Detail

- **Page header:** the existing "Daftar kontrak" back link, the contract number, status label, customer name,
  and the actions on the right with their existing labels: Rekening koran, Catat Pembayaran, Pelunasan
  Dipercepat, Write-off, the "Lanjutkan…" resume buttons when present, and the activate button for drafts.
  Catat Pembayaran is the one primary (cobalt) button when present. Gating and order are unchanged.
- **Summary strip:** API fields only, moved out of the Pembiayaan panel (moved, not duplicated, so each figure
  appears once on the page): Outstanding (`outstanding`), Plafon (`principal`), Tenor, Bunga (with its
  scheme), Tanggal efektif (`start_date`), each with its existing label and formatting. The overdue count, next
  due date, arrears and "paid of total" are omitted (owner's rule 4).
- **Body:** the tabs and their panels in the main column; Nasabah, Aset and Pembiayaan (its remaining fields:
  Harga aset, Uang muka, Tanggal rencana) as stacked fact panels in a 300px right rail from a 1440px viewport
  up (an explicit `min-[1440px]:` breakpoint, not Tailwind's `lg`), so the ten-column schedule keeps the full
  main-column width below that. Under 1440px the panels move below the tabs: three side by side from 1200px
  (each at least 300px wide), stacked full width under 1200px. Each panel's fact list is one column at every
  width and values wrap rather than clip (a 16-digit NIK, a 17-digit amount). No field disappears from the page.
- **Jadwal table:** the dense data table with the status edge and label; the Denda row action stays a text
  link-style button with its existing accessible name.

Add a proposed task to `docs/tasks.md` (Future / Deferred Work): API summary fields on the contract
(for example overdue installment count, paid and total installment counts, next due date, arrears amount), so
the strip can show them later. Proposed only; not part of T48.

### 4.8 Other pages

- **Contract list:** page header with the "Buat Kontrak" action, filters in one compact row, the data table
  with status labels, pagination restyled. Row click behaviour unchanged.
- **Create contract and record payment forms:** the form spacing from §4.3, fields grouped in panels with
  section titles, one primary submit button.
- **Statement:** data table with debit and credit columns right-aligned, exactly as the data arrives.
- **Outstanding report:** the five existing metrics (Total Outstanding, Total AR, NPL, Collection Rate MTD,
  Settlement Cash MTD) become one summary strip, each cell keeping its label, value and secondary line exactly
  as today (NPL amount and count, collected/due and period, the AR and settlement notes). Group names and the
  five loading skeletons are preserved. Then the tables.
- **Aging report:** no summary strip. The "Total portofolio" row stays where FE §2.9 puts it, at the top of
  the contract table, styled as a summary row (sunken background, bold values) so it reads as a total, not a
  contract.
- **Login:** a single centred panel on the canvas, the product name, and the form. No illustration.
- **Dialogs** (settlement, write-off, void, penalty, credit): the dialog treatment from §4.3; destructive
  confirmations use the danger button; the unknown-outcome and spent-key alerts keep their prominence.
- **Navigation:** the dark slate sidebar with Kontrak and the Laporan group; header with user and logout,
  restyled.

**Responsive rule:** tables scroll horizontally inside their own container and never hide a column. The
dashboard `main` currently has `overflow-x-hidden`, so every table needs its own scroll wrapper. Header actions
and the summary strip wrap; when strip cells wrap, every cell keeps its own top and left divider. The Contract
Detail right rail sits below the main column under 1440px (§4.7).

### 4.9 Style guide page

- A route, for example `/dev/styleguide`, rendered only in development: every other environment (production,
  test, unset) answers it with `notFound()` (checked on `process.env.NODE_ENV === "development"`), so it never ships as a reachable page. The builder confirms
  the guard with a test.
- Shows, using the real shared components with static sample data and no API calls: the type scale, colour
  tokens with the contrast ratios from §4.2 and §4.4, every status in both presentations plus one unmapped
  value showing the neutral fallback, buttons of every variant in default, hover, focus, disabled and pending
  states, form controls including invalid and disabled, a money column (the tabular-figure check), the summary
  strip, every state panel (loading, empty, error, denied), the unknown-outcome and spent-key alerts, and a
  dialog.
- A dense table that shows each row-layering combination from §4.4 side by side: plain, hover, selected,
  selected + hover, overdue, overdue + hover, overdue + selected, overdue + selected + hover, and a focused row
  action inside an overdue selected row. Hover combinations are shown with a forced static state so they can
  be checked without a pointer.
- The ADR and FE spec point to it as the living reference for the standard.

### 4.10 Documentation

- **New ADR** (ADR-028; confirmed on 2026-12-07 as the next free number, the highest in `docs/adr/` being
  ADR-027. If another ADR lands first, use the next free number): the Konsol standard, the decision and why (operators' speed and
  legibility over presentation), the alternatives considered (the Kartu angsuran and Jakarta directions;
  approaches A and B), the token tables, the five boundaries, accessibility targets, and the pointer to the
  style guide.
- **FE spec amendments:** the philosophy line (from "shadcn/ui as-is, no custom design system" to "shadcn/ui
  primitives themed by the Konsol standard, ADR-028"); a new §3 convention section summarising tokens,
  patterns, states and the responsive rule; §2.4 updated for the Contract Detail layout and strip; §5's
  "Custom design system / branding" deferral removed; §1.1's UI row notes the theming.
- **Tasks and progress:** close T48 in `docs/tasks.md` and `docs/PROGRESS.md` as usual, and add the proposed
  summary-fields task from §4.7.

---

## 5. Approaches considered

| Approach | What it is | Trade-off | Outcome |
|---|---|---|---|
| A. Tokens, then primitives, then patterns, then page sweep | One token set; restyle `components/ui` once; add shared patterns; move the pages onto them | Consistent and cheap; states that are hard to reach with demo data (denied, API failure, disabled writes) are only checked if contrived per page | Base of the chosen approach |
| **B. A plus a development-only style guide page** | Everything in A, plus one page that renders every pattern in every state | One extra page to keep current and guard in production; in exchange, contrast and states are checked in one repeatable place | **Chosen by the owner** |
| Per-page restyle | Style each page in place with Tailwind classes | Fastest start, but drifts immediately and breaks boundary 5 | Rejected |

The visual direction was chosen the same way, from three mockups of Contract Detail with the same data:
A "Kartu angsuran" (paper installment card, serif, stamps), **B "Konsol" (chosen)**, C "Jakarta" (friendly
modern, Plus Jakarta Sans, top bar).

---

## 6. Accessibility targets

- Text contrast ≥ 4.5:1 (all sizes in this standard are below the large-text threshold); UI component
  boundaries and focus indicators ≥ 3:1. The token tables above meet this; the style guide lists the ratios.
- Disabled controls: their text also meets 4.5:1 (`#66727F` on `#F4F6F8`, 4.53:1), although WCAG exempts
  inactive components. **Intentional exception:** the disabled control's border (`#DDE2E7`, 1.20:1 on canvas)
  does not meet the 3:1 boundary rule. WCAG 1.4.11 exempts inactive components, and the light border is part
  of what marks the control as disabled. This is the only exception in the standard.
- Visible `:focus-visible` on every interactive element; no focus style removed.
- Status never by colour alone (label always present).
- Existing accessible names, roles and dialog focus behaviour unchanged (tests rely on them).

---

## 7. Left to the builder

- Exact token names in `globals.css` beyond the shadcn set (for example how the semantic and sidebar tokens
  are named), and whether values are written as OKLCH or hex.
- The resolved-status colour (§4.2), within its contrast rule.
- Component names and file split for the shared patterns.
- Whether to verify contrast with a unit test over the token values or only on the style guide page (a test is
  preferred if it stays simple).
- Icon usage stays lucide-react as today; sizes follow the type scale.
- The order of the page sweep, and how to group commits.

---

## 8. Risks

- **Restyle hides a state cue.** Mitigation: each page is checked against its states (T48 risk note), the
  style guide shows every cue, and the existing tests that assert alerts, disabled buttons and gating keep
  passing.
- **The font lacks tabular figures.** Mitigation: the style guide's money column check, and the Mono fallback
  for number cells (§4.1).
- **Selector churn in tests.** Tests may change only selectors; a test that needs an assertion changed signals a
  behaviour change and must be treated as a defect, not updated.
- **`next/font/google` availability at build.** Geist is already loaded the same way, so the build path is
  unchanged; the builder confirms the family name `next/font/google` exports.
