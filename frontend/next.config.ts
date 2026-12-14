import type { NextConfig } from "next";

import { assertApiBaseUrlForBuild } from "./lib/api-base-url";

// `NEXT_PUBLIC_*` values are inlined at build time, so a production bundle without an API origin
// would silently ship the development localhost default (review finding). Fail the build instead.
// `next typegen` also runs with NODE_ENV=production, so the guard keys off the actual `build` argv.
if (process.argv.includes("build")) {
  assertApiBaseUrlForBuild();
}

const nextConfig: NextConfig = {
  // The container build (frontend/Dockerfile) traces the app into `.next/standalone`, a self-contained
  // `server.js` that needs no `node_modules` at runtime. It stays off for local builds, where `next start`
  // would only warn that it cannot serve a standalone build.
  output: process.env.NEXT_STANDALONE_OUTPUT === "true" ? "standalone" : undefined,
  cacheComponents: true,
  partialPrefetching: true,
  experimental: {
    instantInsights: {
      // With Cache Components, dev implicitly validates every page for instant navigation. Our
      // operational pages render behind the client-only `AuthGuard` (in-memory session, ADR-023 D2),
      // so the server drops them and the check can only log "could not validate"; `/` is a bare
      // redirect. Validate only segments that opt in with `export const instant` (T49).
      validationLevel: "manual-warning",
    },
  },
  turbopack: {
    rules: {
      "*.css": {
        loaders: ["@tailwindcss/turbopack"],
        as: "*.css",
      },
    },
  },
};

export default nextConfig;
