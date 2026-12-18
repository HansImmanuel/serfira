# Production image of the Next.js frontend. Node matches frontend/.nvmrc.
#
# NEXT_PUBLIC_API_BASE_URL is inlined into the client bundle at build time, so it is a build argument, not a
# runtime variable: the image only ever talks to the API origin it was built for. `next build` refuses to run
# without it rather than ship a bundle that points at localhost.
ARG NODE_IMAGE=node:24.16.0-bookworm-slim

# Stage 1: the committed dependency tree, cached independently of source changes.
FROM ${NODE_IMAGE} AS deps
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci

# Stage 2: the production build, traced into a self-contained standalone server.
FROM ${NODE_IMAGE} AS build
WORKDIR /app
ARG NEXT_PUBLIC_API_BASE_URL
ENV NEXT_PUBLIC_API_BASE_URL=${NEXT_PUBLIC_API_BASE_URL} \
    NEXT_STANDALONE_OUTPUT=true \
    NEXT_TELEMETRY_DISABLED=1
COPY --from=deps /app/node_modules ./node_modules
COPY . .
RUN npm run build

# Stage 3: slim runtime with only the traced server files and the static assets, non-root.
FROM ${NODE_IMAGE} AS runtime
WORKDIR /app
ENV NODE_ENV=production \
    NEXT_TELEMETRY_DISABLED=1 \
    HOSTNAME=0.0.0.0 \
    PORT=3000
COPY --from=build --chown=node:node /app/.next/standalone ./
COPY --from=build --chown=node:node /app/.next/static ./.next/static
USER node
EXPOSE 3000
CMD ["node", "server.js"]
