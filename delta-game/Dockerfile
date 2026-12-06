# From the checkout: docker build -t delta-backend ./delta-game
FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /src
COPY . .
ARG SOURCE_DATE_EPOCH=946684800
RUN --mount=type=cache,target=/root/.m2/repository \
    mvn -B -ntp --settings .mvn/ci-settings.xml -Dmaven.test.skip=true -Dproject.build.outputTimestamp="$SOURCE_DATE_EPOCH" -pl delta-admin -am package \
    && mkdir /delivery && cp delta-admin/target/delta-admin.jar /delivery/app.jar \
    && java -Djarmode=tools -jar /delivery/app.jar extract --layers --launcher --destination /delivery/layers

# The updater may replace /app/app.jar; runtime-identity hashes that exact Maven
# JAR. Boot's exploded launcher (or its small runner JAR) cannot satisfy either
# contract. Keep original ZIP records in their Boot-assigned OCI layers instead.
FROM python:3.13-alpine AS split
WORKDIR /parts
RUN --mount=from=build,source=/delivery,target=/input python - <<'PY'
from collections import Counter
from pathlib import Path
from zipfile import ZipFile

jar = Path('/input/app.jar')
layers = Path('/input/layers')
names = ('dependencies', 'spring-boot-loader', 'snapshot-dependencies', 'application')
for name in names:
    Path(name).mkdir()
spans = [(0, 'application')]
with ZipFile(jar) as archive:
    for entry in sorted(archive.infolist(), key=lambda e: e.header_offset):
        if entry.is_dir():
            name = 'application'
        else:
            name, = (n for n in names if (layers / n / entry.filename).is_file())
        if name != spans[-1][1]:
            spans.append((entry.header_offset, name))
    spans.append((archive.start_dir, 'application'))  # central directory contains offsets
spans.append((jar.stat().st_size, None))
counts = Counter()
with jar.open('rb') as source, open('order', 'w') as order:
    for (start, name), (end, _) in zip(spans, spans[1:]):
        if end > start:
            part = Path(name, str(counts[name]))
            part.write_bytes(source.read(end - start))
            print(part, file=order)
            counts[name] += 1
PY
RUN --mount=from=build,source=/delivery,target=/input xargs cat < order | cmp - /input/app.jar \
    && find /parts -exec touch -t 200001010000 {} +

# Docker Desktop's containerd store reports both packed and unpacked bytes.
# Re-link the official Temurin JRE's complete module set with compression;
# retain its Alpine libraries, fonts, timezones and trust roots (no CDS/JDK).
FROM eclipse-temurin:17-jre-alpine AS temurin
RUN java --list-modules | cut -d@ -f1 | paste -sd, - > /jre-modules

FROM eclipse-temurin:17-jdk-alpine AS link
COPY --from=temurin /jre-modules /tmp/jre-modules
RUN jlink -J-Xmx512m -J-XX:ActiveProcessorCount=2 --add-modules "$(cat /tmp/jre-modules)" --compress=2 --strip-debug \
    --no-header-files --no-man-pages --output /jre

FROM temurin AS os
WORKDIR /app
RUN apk add --no-cache bash libwebp && apk del gnupg && rm -rf "$JAVA_HOME" /jre-modules \
    && addgroup -S -g 10001 delta && adduser -S -D -H -u 10001 -G delta delta \
    && mkdir -p logs .local/platform /www/data/upload /www/data/platform /www/data/private/wxpay \
    && chown -R delta:delta /app /www/data

FROM scratch AS runtime
COPY --from=os / /
COPY --from=link /jre /opt/java/openjdk
ENV JAVA_HOME=/opt/java/openjdk \
    PATH=/opt/java/openjdk/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
    LANG=en_US.UTF-8 LANGUAGE=en_US:en LC_ALL=en_US.UTF-8
WORKDIR /app
COPY --chmod=0555 <<'SH' /usr/local/bin/start-delta
#!/bin/sh
set -eu
# Never overwrite a mounted or updater-provided JAR. Publish atomically so
# interruption on first start cannot leave a partially assembled executable.
if [ ! -e /app/app.jar ]; then
    tmp=$(mktemp /app/.app.jar.XXXXXX)
    trap 'rm -f "$tmp"' EXIT
    (cd /opt/boot && xargs cat < order) > "$tmp"
    mv "$tmp" /app/app.jar
fi
exec java -XX:MaxRAMPercentage=75 -Djava.net.preferIPv4Stack=true -jar /app/app.jar "$@"
SH
# Shape every COPY input all the way down from /. Otherwise BuildKit creates
# /opt and /opt/boot with wall-clock mtimes: identical dependency bytes then
# produce new OCI digests on *every* application-only rebuild.
FROM split AS oci
RUN set -eu; for item in dependencies spring-boot-loader snapshot-dependencies application order; do \
        dest="/layers/$item/opt/boot"; mkdir -p "$dest"; mv "/parts/$item" "$dest/$item"; \
    done; find /layers -exec touch -t 200001010000 {} +

FROM runtime
COPY --link --from=oci /layers/dependencies/ /
COPY --link --from=oci /layers/spring-boot-loader/ /
COPY --link --from=oci /layers/snapshot-dependencies/ /
COPY --link --from=oci /layers/application/ /
COPY --link --from=oci /layers/order/ /
USER 10001:10001
ENV MANAGEMENT_SERVER_PORT=8081
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=3 \
    CMD wget -Y off -q -T 3 -O - http://127.0.0.1:8081/actuator/health \
        | grep -Eq '^[[:space:]]*\{[[:space:]]*"status"[[:space:]]*:[[:space:]]*"UP"[[:space:]]*[,}]' || exit 1
ENTRYPOINT ["/usr/local/bin/start-delta"]
