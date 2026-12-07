# ADR-028: The Konsol Design Standard (T48)

- **Status:** Accepted; implemented by T48
- **Date:** 2026-12-07
- **Deciders:** Hans (solo developer)
- **Relates to:** `06_FRONTEND_SPEC.md` (philosophy line, §1.1, §2.4, §3.6, §5), ADR-024 (exact decimal wire
  format), ADR-026 (reporting metric definitions), T48 design doc
  (`docs/superpowers/specs/2026-12-07-t48-design-foundation-design.md`).

---

## Context

The frontend was the stock shadcn/ui neutral theme: grey primary, Geist, default radius, and a `.dark` palette
that nothing toggled. The FE spec said "use shadcn/ui as-is, no custom design system" and §5 deferred "Custom
design system / branding". Pages styled themselves with ad-hoc classes (amber highlights, mono contract numbers,
three separate status badge maps), so no two screens read quite alike.

The people using it are operations staff in the three roles (ADMIN_OPERASIONAL, FINANCE, MANAJEMEN) who open
many contracts a day, usually on a laptop or desktop. What they need from the interface is speed and certainty
when reading money, identifiers and statuses, not decoration.

---

## Decision

### D1 — One standard: Konsol

The frontend follows one documented standard, **Konsol**: a dense, calm working tool. shadcn/ui stays as the
primitive layer, themed by Konsol's tokens. Light theme only; the unused `.dark` block is removed.

### D2 — Boundaries

T48 and every later screen built on this standard keep to the owner's five boundaries:

1. The standard changes presentation, not business behaviour.
2. Existing API contracts and domain statuses remain unchanged.
3. No new frontend financial calculations.
4. Summary figures come only from API-provided values. Schedule rows are never aggregated in the frontend; a
   figure the API does not provide is omitted, not derived.
5. All pages share the same design tokens and reusable components.

Existing visible copy keeps its wording and capitalisation. Status values render exactly as the API sends them.

### D3 — Typography

Atkinson Hyperlegible Next (400 and 700 only; no other weight class is used, a test enforces it) via
`next/font/google` as `--font-sans` (with `adjustFontFallback: false` and a system fallback stack, because next/font
has no fallback metrics for this family), chosen because it keeps similar
glyphs apart (0/O, 1/l/I, 5/S, 8/B). Numbers, amounts, dates, NIK, phone and contract numbers use tabular figures
(the `.num` class); the face ships them, so the Mono fallback is not used. No generic monospace stack.

| Role | Size / line height | Weight |
|---|---|---|
| Page title | 18 / 24px | bold |
| Section title | 14 / 20px | bold |
| UI baseline | 14 / 20px | regular |
| Dense table cells | 13 / 18px | regular |
| Headers, field labels, secondary text, status labels | 12 / 16px | bold for headers and status, regular otherwise |
| Summary strip value | 16 / 22px | bold |

Nothing smaller than 12px; no CSS case transforms.

### D4 — Colour tokens

Values live in `frontend/app/globals.css` `:root` and are mirrored in `frontend/lib/designTokens.ts`, whose test
proves the two agree and that every listed pair meets its contrast minimum.

| Token | Value | Use |
|---|---|---|
| `background` | `#F4F6F8` | page canvas |
| `card` / `popover` | `#FFFFFF` | panels, tables, dialogs, menus |
| `surface-sunken` | `#FAFBFC` | table header, summary rows |
| `foreground` | `#18212B` | primary text |
| `muted-foreground` | `#636F7B` | secondary text, labels, neutral status text |
| `border` | `#DDE2E7` | decorative dividers |
| `input` | `#7D8996` | control borders (3:1) |
| `primary` | `#2346D6` on `#FFFFFF` | actions, links, active tab, focus ring |
| `primary-hover` | `#3959DA` | primary button on hover (cobalt at 90% over white) |
| `destructive` / `destructive-foreground` / `destructive-hover` | `#C2361B` / `#FFFFFF` / `#C84A32` | danger button at rest and on hover |
| `sidebar` / `sidebar-foreground` / `sidebar-muted` / `sidebar-accent` | `#16202C` / `#A8B3C0` / `#8593A3` / `#26344A` | navigation rail |
| `sidebar-ring` | `#A8B3C0` | focus outline on the sidebar (cobalt fails 3:1 there) |
| `row-hover` / `row-selected` | `#F7F9FB` / `#EEF2FD` | row backgrounds |
| `disabled-foreground` / `-surface` / `-border` | `#66727F` / `#F4F6F8` / `#DDE2E7` | disabled controls |

| Meaning | Text | Tint | Statuses |
|---|---|---|---|
| Success | `#17683F` on tint, `#1E7F4F` on white | `#E3F3EA` | ACTIVE, PAID |
| Warning | `#975A00` | `#FBF1DF` | PARTIALLY_PAID |
| Danger | `#C2361B` | `#FDF3F1` | OVERDUE (plus row tint), VOIDED; errors; destructive actions |
| Resolved | `#1F6B7A` | `#E3F0F2` | CLOSED, SETTLED |
| Neutral | `#636F7B` | `#EEF1F4` | DRAFT, PENDING, POSTED, TERMINATED, WRITTEN_OFF (strike-through) |

Cobalt is for actions, links, the active tab and focus, never a status. Red is for overdue, voided, errors and
destructive actions. A status with no entry (one the API adds later) renders neutral with its text as received;
null or empty renders `–`. One mapping, `components/shared/StatusIndicator.tsx`, serves every page.

### D5 — Spacing, radius, states

- 4px unit; page padding 16px / 20px from `md`; 12px between panels. Table cells 6 × 8px; forms and dialogs
  36px controls and 16px between fields.
- Radius 6px panels and dialogs, 5px controls, 4px status labels. Borders, not shadows, separate panels.
- Focus: a 2px `:focus-visible` ring on every interactive element (the sidebar uses its own light outline).
- Disabled: grey fill, light border, no accent colour, no hover, `cursor: not-allowed`; never hidden.
- **Row layering**, in fixed layers that never replace each other: the 3px status edge (`data-tone`); one
  background by priority, status tint (`data-tint`) > selected tint > expanded (`data-expanded`, a parent row
  whose detail lines are open, row-hover background) > hover > plain; a 2px cobalt selection outline
  (`data-highlighted`); hover only on a plain row; the status label always present.

### D6 — Shared patterns

Pages compose these instead of styling themselves: `StatusLabel` / `statusRowAttributes`, `SummaryStrip` (values
from props only, each cell a named group, values kept whole when they fit, wrapped rather than clipped when they do not), `PageHeader`, `EmptyPanel` (structure only; each page passes its
existing text), and the restyled `ErrorAlert`, `SpentKeyAlert`, `AccessDenied`, `MoneyDisplay`, `DateDisplay`.
Tables scroll horizontally in their own container and never hide a column.

Contract Detail puts its Nasabah, Aset and Pembiayaan fact panels in a 300px right rail only from a 1440px
viewport (`min-[1440px]:`, not `lg`); below that they sit under the tabs (three across from 1200px, stacked
under 1200px) so the schedule keeps the full width. Each fact list is one column and values wrap, never clip.

### D7 — Style guide

`/dev/styleguide` renders every pattern in every state, the type scale and the contrast table. It answers 404
whenever `NODE_ENV` is not `development`. New patterns are added there first.

---

## Accessibility targets

- Text ≥ 4.5:1; component boundaries and focus indicators ≥ 3:1.
- Disabled text also meets 4.5:1 (`#66727F` on `#F4F6F8`, 4.53:1).
- **One intentional exception:** the disabled control's border (`#DDE2E7`, 1.20:1 on canvas) is below 3:1.
  WCAG 1.4.11 exempts inactive components, and the light border is part of what marks the control disabled.
- Status is never carried by colour alone.
- Accessible names, roles and dialog focus behaviour are unchanged.

---

## Alternatives

- **Visual directions.** Three mockups of Contract Detail with the same data: "Kartu angsuran" (paper
  installment card, serif, stamps), "Konsol" (chosen) and "Jakarta" (friendly modern, Plus Jakarta Sans, top
  bar). Konsol won on reading speed for dense money and status data.
- **Approach A:** tokens, primitives, patterns, page sweep, with no style guide. Cheaper, but states hard to
  reach with demo data would only be checked if contrived per page.
- **Approach B (chosen):** A plus the development-only style guide, which checks contrast and states in one
  repeatable place.
- **Per-page restyle:** fastest to start, drifts immediately, breaks boundary 5. Rejected.

---

## Consequences

- One token change restyles every page; the contrast test fails if a token pair drops below its minimum.
- Summary figures the API does not provide (overdue count, next due date, arrears, paid of total) are absent
  until the API offers them; a proposed task in `docs/tasks.md` covers that.
- No dark mode and no mobile navigation; each would be a new task.
- The style guide page is one more page to keep current.
