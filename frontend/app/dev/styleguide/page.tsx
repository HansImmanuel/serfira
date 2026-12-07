import { notFound } from "next/navigation";

import { StyleGuide } from "@/components/styleguide/StyleGuide";

/**
 * Development-only reference for the Konsol standard (ADR-028, spec §4.9). A production build answers 404, so
 * the page never ships as a reachable route. It sits outside `(dashboard)` and needs no session.
 */
export default function StyleGuidePage() {
  if (process.env.NODE_ENV === "production") {
    notFound();
  }
  return <StyleGuide />;
}
