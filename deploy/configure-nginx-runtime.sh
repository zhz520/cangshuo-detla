#!/bin/sh
# Pinned nginx.org packages, verified by apk against the key in the digest-pinned base.
set -eu
test -s /etc/apk/keys/nginx_signing.rsa.pub
grep -q '^3\.23\.' /etc/alpine-release
repo=https://nginx.org/packages/alpine/v3.23/main
apk add --no-cache --upgrade --repository "$repo" nginx=1.30.8-r1 nginx-module-geoip=1.30.8-r1 nginx-module-image-filter=1.30.8-r1 nginx-module-xslt=1.30.8-r1 nginx-module-acme=1.30.8.0.4.2-r1 nginx-module-njs=1.30.8.1.0.2-r1
apk upgrade --no-cache --repository "$repo"
nginx -v 2>&1 | grep -Fx 'nginx version: nginx/1.30.8'
njs -v
apk list --installed musl
