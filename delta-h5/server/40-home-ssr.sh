#!/bin/sh
set -eu
# Nginx's entrypoint starts the worker only for the opt-in image. Its absence never redirects APIs.
su -s /bin/sh nginx -c 'export LD_LIBRARY_PATH=/opt/delta/node-lib; exec /usr/local/bin/node --max-old-space-size=24 --max-semi-space-size=1 --v8-pool-size=1 /opt/delta/h5-ssr/home.mjs' &
