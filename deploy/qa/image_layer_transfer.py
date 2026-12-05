#!/usr/bin/env python3
"""Build/load a compact Docker v2 save stream using trusted local baseline layers.

Both commands are offline file transforms; they never talk to Docker, tag images or
deploy. Inputs are image-only archives in private operator-controlled directories.
"""
import argparse
import contextlib
import gzip
import hashlib
import io
import json
from pathlib import Path
import re
import tarfile


def need(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    h = hashlib.sha256()
    with path.open("rb") as f:
        for block in iter(lambda: f.read(1024 * 1024), b""):
            h.update(block)
    return h.hexdigest()


def data(t, name, limit=2**20):
    m = t.getmember(name)
    need(m.isfile() and m.size <= limit, "invalid metadata")
    with t.extractfile(m) as f:
        return f.read()


def catalog(t):
    rows = json.loads(data(t, "manifest.json"))
    need(isinstance(rows, list) and 0 < len(rows) <= 16, "invalid image count")
    layers, images = {}, {}
    for r in rows:
        cfg = data(t, r["Config"])
        digest = hashlib.sha256(cfg).hexdigest()
        diffs = json.loads(cfg)["rootfs"]["diff_ids"]
        need(len(diffs) == len(r["Layers"]) and 0 < len(diffs) <= 128, "invalid layer sequence")
        need(all(re.fullmatch(r"sha256:[0-9a-f]{64}", d) for d in diffs), "invalid diff ID")
        for d, member in zip(diffs, r["Layers"]):
            need(t.getmember(member).isfile(), "regular layers required")
            layers[d] = member
        for tag in r["RepoTags"]:
            need(isinstance(tag, str) and tag not in images, "duplicate image tag")
            images[tag] = (digest, cfg, diffs)
    return images, layers


def identities(images, expected):
    need(isinstance(expected, dict) and expected and
         {tag: "sha256:" + row[0] for tag, row in images.items()} == expected, "image pins differ")


def add(tar, name, raw):
    m = tarfile.TarInfo(name)
    m.size, m.mode = len(raw), 0o600
    tar.addfile(m, io.BytesIO(raw))


@contextlib.contextmanager
def fresh(path):
    with path.open("xb") as f:
        try:
            yield f
        except BaseException:
            f.close()
            path.unlink()
            raise


def pack(current, baseline, pins, out):
    with tarfile.open(current, "r:") as new, tarfile.open(baseline, "r:") as old:
        images, layers = catalog(new)
        old_images, old_layers = catalog(old)
        identities(images, pins["new"])
        identities(old_images, pins["old"])
        missing = sorted(layers.keys() - old_layers.keys())
        rows = [{"tag": tag, "config": row[0]} for tag, row in images.items()]
        with fresh(out) as fd, tarfile.open(fileobj=fd, mode="w") as patch:
            add(patch, "images.json", json.dumps(rows).encode())
            for h, cfg, _ in {r[0]: r for r in images.values()}.values():
                add(patch, h + ".json", cfg)
            for d in missing:
                m = new.getmember(layers[d])
                info = tarfile.TarInfo(d[7:])
                info.size = m.size
                with new.extractfile(m) as layer:
                    patch.addfile(info, layer)
    return {"allLayers": len(layers), "newLayers": len(missing), "bytes": out.stat().st_size,
            "sha256": sha(out)}


def restore(patch, baseline, pins, expected_sha, out, tmp):
    import tempfile
    need(sha(patch) == expected_sha, "patch SHA-256 mismatch")
    with tarfile.open(patch, "r:") as delta, tarfile.open(baseline, "r:") as old:
        old_images, old_layers = catalog(old)
        identities(old_images, pins["old"])
        rows = json.loads(data(delta, "images.json"))
        need(len(rows) == len(pins["new"]) and
             {r["tag"]: "sha256:" + r["config"] for r in rows} == pins["new"], "target pins differ")
        seen, cfgs, manifest = set(), set(), []
        with fresh(out) as fd, tarfile.open(fileobj=fd, mode="w") as new:
            for r in rows:
                h = r["config"]
                need(re.fullmatch("[a-f0-9]{64}", h), "invalid config ID")
                name = h + ".json"
                cfg = data(delta, name)
                need(hashlib.sha256(cfg).hexdigest() == h, "config mismatch")
                if h not in cfgs:
                    add(new, name, cfg)
                    cfgs.add(h)
                layers = json.loads(cfg)["rootfs"]["diff_ids"]
                need(0 < len(layers) <= 128, "bad layer count")
                names = []
                for d in layers:
                    need(re.fullmatch("sha256:[a-f0-9]{64}", d), "invalid layer digest")
                    member = d[7:] + "/layer.tar"
                    names.append(member)
                    if d in seen:
                        continue
                    seen.add(d)
                    src, key = (old, old_layers[d]) if d in old_layers else (delta, d[7:])
                    m = src.getmember(key)
                    need(m.isfile(), "regular layer required")
                    with src.extractfile(m) as raw, tempfile.TemporaryFile(dir=tmp) as buf:
                        magic = raw.read(2)
                        raw.seek(0)
                        stream = gzip.GzipFile(fileobj=raw) if magic == b"\x1f\x8b" else raw
                        actual = hashlib.sha256()
                        for block in iter(lambda: stream.read(1024 * 1024), b""):
                            actual.update(block)
                            buf.write(block)
                        need("sha256:" + actual.hexdigest() == d, "uncompressed layer mismatch")
                        info = tarfile.TarInfo(member)
                        info.size = buf.tell()
                        buf.seek(0)
                        new.addfile(info, buf)
                manifest.append({"Config": name, "RepoTags": [r["tag"]], "Layers": names})
            add(new, "manifest.json", json.dumps(manifest).encode())
    return {"verifiedLayers": len(seen), "images": len(rows), "bytes": out.stat().st_size}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="action", required=True)
    for action in ("pack", "restore"):
        p = sub.add_parser(action)
        for name in ("baseline", "pins", "out", "current" if action == "pack" else "patch"):
            p.add_argument("--" + name, type=Path, required=True)
        if action == "restore":
            p.add_argument("--patch-sha", required=True)
    a = parser.parse_args()
    pins = json.loads(a.pins.read_bytes())
    result = (pack(a.current, a.baseline, pins, a.out) if a.action == "pack" else
              restore(a.patch, a.baseline, pins, a.patch_sha, a.out, a.out.parent))
    print(json.dumps(result))


if __name__ == "__main__":
    main()
