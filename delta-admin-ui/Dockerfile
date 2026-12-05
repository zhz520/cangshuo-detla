# Monorepo root context (see Dockerfile.dockerignore):
# docker build -f delta-admin-ui/Dockerfile -t delta-admin .
ARG SERVER_STAGE=standard_server
FROM node:26.13.1-bookworm-slim AS build
WORKDIR /src/delta-admin-ui
COPY delta-admin-ui/package.json delta-admin-ui/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY contracts/center-modal.css contracts/center-modal-gesture.ts /src/contracts/
COPY contracts/grid-list-morph.ts contracts/GridListToggle.vue contracts/elastic-quantity.ts contracts/spring-sheet.ts contracts/VerifiedPlayerBadge.vue /src/contracts/
COPY delta-admin-ui/ ./
RUN npm run build

# Use the release packager's tree hash, not the commit, entry-point hash, or
# ZIP digest. No tenant config or host-built dist enters the build context.
FROM python:3.13-alpine AS metadata
WORKDIR /build
COPY deploy/qa/build_identity.py delta-admin-ui/package.json delta-game/delta-admin/src/main/resources/platform/catalog.json ./
COPY --from=build /src/delta-admin-ui/dist ./dist
RUN python - <<'PY'
import json
from pathlib import Path
from build_identity import GENERATED_VERSION_FILE, tree_sha256

dist = Path('dist')
version = json.loads(Path('package.json').read_text())['version']
if version != json.loads(Path('catalog.json').read_text())['version']:
    raise ValueError('component/catalog version mismatch')
metadata = {'version': version, 'component': 'admin', 'buildId': tree_sha256(dist)}
(dist / GENERATED_VERSION_FILE).write_text(json.dumps(metadata), encoding='utf-8')
PY

FROM nginx:1.30-alpine AS standard_server
# Opt-in for the 520 kernel. Upgrade the signed vendor packages before use.
FROM nginx:1.30.3-alpine3.23@sha256:0d3b80406a13a767339fbe2f41406d6c7da727ab89cf8fae399e81f780f814d1 AS server520
COPY deploy/configure-nginx-runtime.sh /tmp/configure-nginx-runtime.sh
RUN /bin/sh /tmp/configure-nginx-runtime.sh && rm /tmp/configure-nginx-runtime.sh

FROM ${SERVER_STAGE}
RUN rm -f /usr/share/nginx/html/index.html /usr/share/nginx/html/50x.html
COPY delta-admin-ui/nginx.conf /etc/nginx/conf.d/default.conf
COPY delta-admin-ui/docker-healthcheck.js /usr/local/lib/delta-health.js
COPY --from=metadata /build/dist/cangshuo-version.json /usr/local/share/delta-image-version.json
COPY --from=metadata /build/dist/ /usr/share/nginx/html/
HEALTHCHECK --interval=15s --timeout=5s --start-period=5s --retries=3 \
    CMD meta=$(wget -Y off -q -T 3 -O - http://127.0.0.1/cangshuo-version.json) && \
        DELTA_META="$meta" njs /usr/local/lib/delta-health.js admin /usr/local/share/delta-image-version.json >/dev/null 2>&1 || exit 1
