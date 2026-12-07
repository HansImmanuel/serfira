import type { Metadata } from "next";
import { Atkinson_Hyperlegible_Next } from "next/font/google";

import { Providers } from "./providers";
import "./globals.css";
import { cn } from "@/lib/utils";

// Konsol typeface (ADR-028): keeps 0/O, 1/l/I, 5/S and 8/B apart for NIK, plates, contract numbers and amounts.
// next/font has no fallback metrics for this family, so the generated size-adjusted fallback is turned off (it only
// logged a warning on every request) and the system stack below shows until the font loads.
const sans = Atkinson_Hyperlegible_Next({
  subsets: ["latin"],
  weight: ["400", "700"],
  variable: "--font-sans",
  adjustFontFallback: false,
  fallback: ["system-ui", "Segoe UI", "Roboto", "Arial", "sans-serif"],
});

export const metadata: Metadata = {
  title: "Serfira — Layanan Pembiayaan",
  description: "Aplikasi operasional pembiayaan multiguna.",
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html lang="id" className={cn("font-sans", sans.variable)}>
      <body>
        <Providers>{children}</Providers>
      </body>
    </html>
  );
}
