# Monorepo root context (see Dockerfile.dockerignore):
# docker build -f delta-h5/Dockerfile -t delta-h5 .
ARG SERVER_STAGE=standard_server
ARG RENDERER_NODE_IMAGE=node:22.23.3-alpine3.24
FROM node:26.13.1-bookworm-slim AS build
WORKDIR /src/delta-h5
COPY delta-h5/package.json delta-h5/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --include=dev --no-audit --no-fund
COPY contracts/api-types.d.ts contracts/ui-motion.json contracts/h5-route-migration.json /src/contracts/
COPY contracts/center-modal.css contracts/center-modal-gesture.ts /src/contracts/
COPY contracts/grid-list-morph.ts contracts/GridListToggle.vue contracts/elastic-quantity.ts contracts/spring-sheet.ts contracts/VerifiedPlayerBadge.vue /src/contracts/
COPY delta-h5/ ./
RUN npm run build

# Use the release packager's tree hash, not the commit, entry-point hash, or
# ZIP digest. No tenant config or host-built dist enters the build context.
FROM python:3.13-alpine AS metadata
WORKDIR /build
COPY deploy/qa/build_identity.py delta-h5/package.json delta-game/delta-admin/src/main/resources/platform/catalog.json ./
COPY --from=build /src/delta-h5/dist ./dist
RUN python - <<'PY'
import json
from pathlib import Path
from build_identity import GENERATED_VERSION_FILE, tree_sha256

dist = Path('dist')
version = json.loads(Path('package.json').read_text())['version']
if version != json.loads(Path('catalog.json').read_text())['version']:
    raise ValueError('component/catalog version mismatch')
metadata = {'version': version, 'component': 'h5', 'buildId': tree_sha256(dist)}
(dist / GENERATED_VERSION_FILE).write_text(json.dumps(metadata), encoding='utf-8')
PY

FROM nginx:1.30-alpine AS standard_server
# Opt-in for the 520 kernel. Upgrade the signed vendor packages before use.
FROM nginx:1.30.3-alpine3.23@sha256:0d3b80406a13a767339fbe2f41406d6c7da727ab89cf8fae399e81f780f814d1 AS server520
COPY deploy/configure-nginx-runtime.sh /tmp/configure-nginx-runtime.sh
RUN /bin/sh /tmp/configure-nginx-runtime.sh && rm /tmp/configure-nginx-runtime.sh

FROM ${SERVER_STAGE} AS static
RUN rm -f /usr/share/nginx/html/index.html /usr/share/nginx/html/50x.html
COPY delta-admin-ui/nginx.conf /etc/nginx/conf.d/default.conf
COPY delta-admin-ui/docker-healthcheck.js /usr/local/lib/delta-health.js
COPY --from=metadata /build/dist/cangshuo-version.json /usr/local/share/delta-image-version.json
COPY --from=metadata /build/dist/ /usr/share/nginx/html/
HEALTHCHECK --interval=15s --timeout=5s --start-period=5s --retries=3 \
    CMD meta=$(wget -Y off -q -T 3 -O - http://127.0.0.1/cangshuo-version.json) && \
        DELTA_META="$meta" njs /usr/local/lib/delta-health.js h5 /usr/local/share/delta-image-version.json >/dev/null 2>&1 || exit 1

# Per-instance opt-in target. Generic builds still finish with the static-only stage below.
FROM build AS renderer-build
ENV NODE_ENV=production
RUN ./node_modules/.bin/vite build --config vite.ssr-home.config.ts && \
    node --input-type=module -e "const r=await import('./dist-ssr/entry-server.mjs');await r.prepareRenderer();if(typeof r.renderHome!=='function')process.exit(1)"

FROM ${RENDERER_NODE_IMAGE} AS renderer-node
FROM static AS home-ssr
ENV NODE_ENV=production
ARG SSR_PUBLIC_ORIGIN
COPY --from=renderer-node /usr/local/bin/node /usr/local/bin/node
COPY --from=renderer-node /usr/lib/libstdc++.so.6* /opt/delta/node-lib/
COPY --from=renderer-node /usr/lib/libgcc_s.so.1 /opt/delta/node-lib/
COPY delta-h5/server/home-location.conf /etc/nginx/delta-home/location.conf
# The renderer runs as nginx; a private checkout must not make its modules root-only.
COPY --chmod=0644 delta-h5/server/home.mjs delta-h5/server/admission-discovery.mjs /opt/delta/h5-ssr/
COPY --from=renderer-build /src/delta-h5/dist-ssr/ /opt/delta/h5-ssr/dist-ssr/
COPY --chmod=0755 delta-h5/server/40-home-ssr.sh /docker-entrypoint.d/40-home-ssr.sh
COPY --chmod=0755 delta-h5/server/health.sh /usr/local/bin/delta-home-health
# This opt-in container also hosts Vue. Do not size Nginx workers from host CPU count.
RUN chmod 0755 /opt/delta/h5-ssr && su -s /bin/sh nginx -c 'test -r /opt/delta/h5-ssr/home.mjs && test -r /opt/delta/h5-ssr/admission-discovery.mjs && test -r /opt/delta/h5-ssr/dist-ssr/entry-server.mjs' && \
    sed -i -E 's/^[[:space:]]*worker_processes[[:space:]]+auto;/worker_processes 1;/' /etc/nginx/nginx.conf && \
    grep -Eq '^[[:space:]]*worker_processes[[:space:]]+1;' /etc/nginx/nginx.conf && \
    LD_LIBRARY_PATH=/opt/delta/node-lib node -e 'const x=process.argv[1],u=new URL(x);if(u.protocol!=="https:"||u.origin!==x)process.exit(1)' "$SSR_PUBLIC_ORIGIN" && \
    printf '%s\n' "$SSR_PUBLIC_ORIGIN" > /opt/delta/h5-ssr/public-origin && \
    sed -i '/^    location = \/index.html {/i\    include /etc/nginx/delta-home/location.conf;' /etc/nginx/conf.d/default.conf && \
    grep -Fq 'include /etc/nginx/delta-home/location.conf;' /etc/nginx/conf.d/default.conf
HEALTHCHECK --interval=15s --timeout=6s --start-period=5s --retries=3 CMD ["/usr/local/bin/delta-home-health"]

FROM static AS default
