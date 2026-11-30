#!/bin/sh
set -eu
meta=$(wget -Y off -q -T 3 -O - http://127.0.0.1/cangshuo-version.json)
DELTA_META="$meta" njs /usr/local/lib/delta-health.js h5 /usr/local/share/delta-image-version.json >/dev/null 2>&1
# Verify the active Nginx -> renderer link, not merely an open port or the SPA fallback.
wget -Y off -S -T 2 -O /dev/null http://127.0.0.1/__delta_home_status 2>&1 | grep -Eq 'HTTP/[0-9.]+ 204([[:space:]]|$)'
