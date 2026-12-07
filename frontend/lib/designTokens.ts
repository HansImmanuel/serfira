/**
 * The Konsol design tokens (ADR-028, spec §4.2–§4.4) as typed values. `app/globals.css` holds the same values as
 * CSS custom properties; `designTokens.test.ts` proves the two agree and that every pair below meets its WCAG
 * contrast minimum. The style guide reads the ratios from here.
 */

export const TOKENS = {
  background: "#F4F6F8",
  foreground: "#18212B",
  card: "#FFFFFF",
  "card-foreground": "#18212B",
  popover: "#FFFFFF",
  "popover-foreground": "#18212B",
  primary: "#2346D6",
  "primary-foreground": "#FFFFFF",
  "primary-hover": "#3959DA",
  secondary: "#EEF1F4",
  "secondary-foreground": "#18212B",
  muted: "#EEF1F4",
  "muted-foreground": "#636F7B",
  accent: "#F7F9FB",
  "accent-foreground": "#18212B",
  destructive: "#C2361B",
  "destructive-foreground": "#FFFFFF",
  "destructive-hover": "#C84A32",
  border: "#DDE2E7",
  input: "#7D8996",
  ring: "#2346D6",
  "surface-sunken": "#FAFBFC",
  "row-hover": "#F7F9FB",
  "row-selected": "#EEF2FD",
  "disabled-foreground": "#66727F",
  "disabled-surface": "#F4F6F8",
  "disabled-border": "#DDE2E7",
  sidebar: "#16202C",
  "sidebar-foreground": "#A8B3C0",
  "sidebar-muted": "#8593A3",
  "sidebar-accent": "#26344A",
  "sidebar-accent-foreground": "#FFFFFF",
  "sidebar-hover": "#1D2938",
  "sidebar-border": "#26344A",
  "sidebar-ring": "#A8B3C0",
  "tone-success": "#1E7F4F",
  "tone-success-on-tint": "#17683F",
  "tint-success": "#E3F3EA",
  "tone-warning": "#975A00",
  "tint-warning": "#FBF1DF",
  "tone-danger": "#C2361B",
  "tint-danger": "#FDF3F1",
  "tone-resolved": "#1F6B7A",
  "tint-resolved": "#E3F0F2",
  "tone-neutral": "#636F7B",
  "tint-neutral": "#EEF1F4",
} as const satisfies Record<string, `#${string}`>;

export type TokenName = keyof typeof TOKENS;

export interface ContrastPair {
  name: string;
  fg: TokenName;
  bg: TokenName;
  /** 4.5 for text, 3 for component boundaries and focus indicators (WCAG 1.4.3 / 1.4.11). */
  min: 3 | 4.5;
}

function pair(fg: TokenName, bg: TokenName, min: 3 | 4.5): ContrastPair {
  return { name: `${fg} on ${bg}`, fg, bg, min };
}

/**
 * Every documented foreground/background combination (ADR-028 D4, spec §4.2 and §4.4): text at 4.5:1, component
 * boundaries, focus indicators, the selection outline and status edges at 3:1.
 */
export const CONTRAST_PAIRS: ContrastPair[] = [
  // Ink and secondary text on every surface they appear on.
  pair("foreground", "card", 4.5),
  pair("foreground", "background", 4.5),
  pair("foreground", "surface-sunken", 4.5),
  pair("foreground", "row-hover", 4.5),
  pair("foreground", "row-selected", 4.5),
  pair("foreground", "tint-danger", 4.5),
  pair("card-foreground", "card", 4.5),
  pair("popover-foreground", "popover", 4.5),
  pair("secondary-foreground", "secondary", 4.5),
  pair("accent-foreground", "accent", 4.5),
  pair("muted-foreground", "card", 4.5),
  pair("muted-foreground", "background", 4.5),
  pair("muted-foreground", "surface-sunken", 4.5),
  pair("muted-foreground", "muted", 4.5),
  pair("muted-foreground", "tint-neutral", 4.5),
  pair("muted-foreground", "row-hover", 4.5),
  pair("muted-foreground", "row-selected", 4.5),
  pair("muted-foreground", "tint-danger", 4.5),
  // Semantic status text on its tint and on white.
  pair("tone-neutral", "tint-neutral", 4.5),
  pair("tone-success-on-tint", "tint-success", 4.5),
  pair("tone-warning", "tint-warning", 4.5),
  pair("tone-danger", "tint-danger", 4.5),
  pair("tone-resolved", "tint-resolved", 4.5),
  pair("tone-success", "card", 4.5),
  pair("tone-warning", "card", 4.5),
  pair("tone-danger", "card", 4.5),
  pair("tone-resolved", "card", 4.5),
  pair("tone-neutral", "card", 4.5),
  // Errors and destructive text on panels and on the canvas.
  pair("destructive", "card", 4.5),
  pair("destructive", "background", 4.5),
  // Interactive colours: buttons at rest and on hover, links, disabled controls.
  pair("primary-foreground", "primary", 4.5),
  pair("primary-foreground", "primary-hover", 4.5),
  pair("destructive-foreground", "destructive", 4.5),
  pair("destructive-foreground", "destructive-hover", 4.5),
  pair("primary", "card", 4.5),
  pair("primary", "background", 4.5),
  pair("disabled-foreground", "disabled-surface", 4.5),
  // Navigation rail.
  pair("sidebar-foreground", "sidebar", 4.5),
  pair("sidebar-foreground", "sidebar-hover", 4.5),
  pair("sidebar-muted", "sidebar", 4.5),
  pair("sidebar-accent-foreground", "sidebar-accent", 4.5),
  // Component boundaries, focus and selection (3:1).
  pair("input", "card", 3),
  pair("input", "background", 3),
  pair("destructive", "tint-danger", 3),
  pair("ring", "card", 3),
  pair("ring", "background", 3),
  pair("sidebar-ring", "sidebar", 3),
  pair("primary", "row-selected", 3),
  pair("primary", "tint-danger", 3),
];

/**
 * Tokens with no contrast requirement, each with the reason. Every other token must appear in a pair above, and
 * the token test enforces that.
 */
export const DECORATIVE_TOKENS: Partial<Record<TokenName, string>> = {
  border: "decorative divider between surfaces (WCAG 1.4.11 does not apply)",
  "disabled-border": "inactive control border: the ADR-028 exception (WCAG 1.4.11 exempts inactive components)",
  "sidebar-border": "decorative divider inside the navigation rail",
};

function channel(value: number): number {
  const c = value / 255;
  return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
}

function luminance(hex: string): number {
  const digits = hex.replace("#", "");
  const [r, g, b] = [0, 2, 4].map((offset) => channel(parseInt(digits.slice(offset, offset + 2), 16)));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

/** WCAG 2.x contrast ratio between two `#RRGGBB` colours, from 1 to 21. */
export function contrastRatio(foreground: string, background: string): number {
  const [light, dark] = [luminance(foreground), luminance(background)].sort((a, b) => b - a);
  return (light + 0.05) / (dark + 0.05);
}
