#!/usr/bin/env python3
"""Transfer a small recipe and rehydrate an identical, independently pinned shared TAR.

No network, shell, extraction, service control or deployment. The seed directory is an
operator-selected immutable release stage, never an instance directory or a backup.
"""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import struct
import tarfile

NAMES = {"candidate.jar", "previous.jar", *(f"cangshuo-{c}.zip" for c in ("backend", "admin", "h5"))}
MAGIC = b"DELTA-TAR-REUSE-1\n"
MAX_INLINE = 4 * 1024 * 1024
CHUNK = 1024 * 1024


def need(value, msg):
    if not value:
        raise ValueError(msg)


def digest(path):
    with path.open("rb") as stream:
        h = hashlib.sha256()
        for block in iter(lambda: stream.read(CHUNK), b""):
            h.update(block)
        return h.hexdigest()


def checked(path, expected):
    need(re.fullmatch("[a-f0-9]{64}", expected) and digest(path) == expected, "independent SHA-256 mismatch")


def exclusive(path, writer):
    # Never replace a completed or an uncertain earlier output.
    with path.open("xb") as out:
        try:
            if os.name == "posix":
                os.fchmod(out.fileno(), 0o600)
            writer(out)
            out.flush()
        except BaseException:
            out.close()
            path.unlink()
            raise


def pack(archive, recipe, expected):
    checked(archive, expected)
    # tarfile supplies offsets only; no paths in the input archive are extracted.
    with tarfile.open(archive, "r:") as tar:
        members = [m for m in tar if m.name in NAMES]
    need(len(members) == len(NAMES) and {m.name for m in members} == NAMES and
         all(m.isreg() and not m.sparse and m.size > 0 for m in members), "incomplete or ambiguous seed set")
    size = archive.stat().st_size
    need(0 <= size - sum(m.size for m in members) <= MAX_INLINE, "unexpected inline payload; use full transfer")
    parts, raw = [], bytearray()
    with archive.open("rb") as f:
        for m in members:
            gap = m.offset_data - f.tell()
            need(0 <= gap <= MAX_INLINE - len(raw), "invalid layout")
            raw.extend(f.read(gap))
            h = hashlib.sha256()
            left = m.size
            while left:
                data = f.read(min(left, CHUNK))
                need(data, "truncated archive")
                h.update(data)
                left -= len(data)
            parts.append([gap, m.name, m.size, h.hexdigest()])
        raw.extend(f.read(MAX_INLINE + 1 - len(raw)))
        need(f.tell() == size and len(raw) <= MAX_INLINE, "invalid trailer")
    header = json.dumps(parts, separators=(",", ":")).encode()
    exclusive(recipe, lambda out: out.write(MAGIC + struct.pack(">I", len(header)) + header + raw))
    return {"archiveBytes": size, "recipeBytes": recipe.stat().st_size, "recipeSha256": digest(recipe)}


def restore(recipe, seed, archive, expected, recipe_sha):
    need(recipe.stat().st_size <= MAX_INLINE + 8192, "recipe too large")
    checked(recipe, recipe_sha)
    with recipe.open("rb") as f:
        need(f.read(len(MAGIC)) == MAGIC, "unsupported recipe")
        length = int.from_bytes(f.read(4), "big")
        need(0 < length <= 4096, "bad recipe header")
        parts = json.loads(f.read(length))
        raw = io.BytesIO(f.read())
    need(isinstance(parts, list) and len(parts) == len(NAMES) and
         all(isinstance(v, list) and len(v) == 4 for v in parts) and
         {p[1] for p in parts} == NAMES, "unknown or duplicate seed name")
    seed = seed.resolve(strict=True)

    def build(out):
        total = hashlib.sha256()

        def write(b):
            total.update(b)
            out.write(b)

        for gap, name, size, sha in parts:
            need(type(gap) is int and 0 <= gap <= MAX_INLINE and type(size) is int and size > 0 and
                 isinstance(sha, str) and re.fullmatch("[a-f0-9]{64}", sha), "invalid seed descriptor")
            prefix = raw.read(gap)
            need(len(prefix) == gap, "truncated prefix")
            write(prefix)
            path = seed / name
            need(path.resolve(strict=True) == path and path.is_file() and path.stat().st_size == size,
                 "seed is missing, redirected or changed")
            h = hashlib.sha256()
            with path.open("rb") as f:
                for block in iter(lambda: f.read(CHUNK), b""):
                    h.update(block)
                    write(block)
            need(h.hexdigest() == sha, "seed digest mismatch")
        write(raw.read())
        need(total.hexdigest() == expected, "reconstructed TAR differs from approved TAR")
    exclusive(archive, build)
    return {"archiveBytes": archive.stat().st_size, "archiveSha256": expected}


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    sub = ap.add_subparsers(dest="action", required=True)
    for action in ("pack", "restore"):
        p = sub.add_parser(action)
        for k in ("archive", "recipe"):
            p.add_argument("--" + k, required=True, type=Path)
        p.add_argument("--archive-sha", required=True)
        if action == "restore":
            p.add_argument("--seed", required=True, type=Path)
            p.add_argument("--recipe-sha", required=True)
    a = ap.parse_args()
    try:
        data = (pack(a.archive, a.recipe, a.archive_sha) if a.action == "pack" else
                restore(a.recipe, a.seed, a.archive, a.archive_sha, a.recipe_sha))
        print(json.dumps(data))
    except (ValueError, OSError, TypeError, tarfile.TarError) as err:
        ap.exit(2, f"release archive verification stopped: {err}\n")


if __name__ == "__main__":
    main()
