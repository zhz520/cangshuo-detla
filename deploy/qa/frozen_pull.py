"""520 transport only. Standalone Python 3.6+ stdlib; one private JSON request on stdin.

For kind=images add delta={"receipt": direct_receipt, "transfer": image_transfer}.
pins.qaSha256 must be the independently staged direct-receipt.json SHA. Omit delta
for the full ZIP/gzip/TAR path. Both return {name, size, sha256}; report=true opts
into {archive: <same receipt>, transfer: <mode and measured byte counts>}.
No URL, token or payload is logged. This helper does not load or switch images.
"""
import contextlib
import gzip
import hashlib
import http.client
import itertools
import json
import os
from pathlib import Path
import re
import shutil
import stat
import struct
import sys
import tarfile
import tempfile
import urllib.parse
import urllib.request
import zipfile

BLOCK = 1024 * 1024
MAX = 4 * 1024 ** 3
PARENT = Path("/opt/apps/520/releases")


def need(ok, reason):
    if not ok:
        raise ValueError(reason)


def safe_url(url):
    need(isinstance(url, str) and all(ord(c) < 128 for c in url), "URL encoding")
    need(not re.search(r"[\x00-\x20\x7f\\]", url), "URL syntax")
    p = urllib.parse.urlsplit(url)
    need(p.scheme == "https" and not p.fragment and p.username is None and p.password is None
         and p.port in (None, 443) and (p.hostname or "").endswith(
             (".blob.core.windows.net", ".actions.githubusercontent.com", ".githubusercontent.com")), "URL origin")
    return url


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        raise ValueError("unexpected redirect")


def download(url):
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())
    return opener.open(safe_url(url), timeout=90)


def record(value, name):
    need(set(value) == {"name", "size", "sha256"} and value["name"] == name
         and type(value["size"]) is int and 0 < value["size"] <= MAX
         and re.fullmatch("[0-9a-f]{64}", value["sha256"]), "invalid transport pin")
    return value


def copy_checked(src, dst, pin):
    h = hashlib.sha256()
    n = 0
    for b in iter(lambda: src.read(BLOCK), b""):
        n += len(b)
        need(n <= pin["size"], "size exceeds pin")
        h.update(b)
        dst.write(b)
    need(n == pin["size"] and h.hexdigest() == pin["sha256"], "digest or size mismatch")


def restore(stream, stage, outer, compressed, archive):
    """No final path until all three hashes (including exact gzip member) match."""
    dst = stage / "cloud-images.tar"
    need(not os.path.lexists(str(dst)), "image already present")
    total, _, free = shutil.disk_usage(str(stage))
    need(free - outer["size"] - compressed["size"] - archive["size"] > total * .15, "space")
    with tempfile.TemporaryDirectory(prefix=".direct-", dir=str(stage)) as tmp:
        with tempfile.TemporaryFile(dir=tmp) as wrapped, tempfile.TemporaryFile(dir=tmp) as member:
            copy_checked(stream, wrapped, outer)
            wrapped.seek(0)
            with zipfile.ZipFile(wrapped) as z:
                infos = z.infolist()
                need(len(infos) == 1 and infos[0].filename == "images.tar.gz"
                     and infos[0].file_size == compressed["size"]
                     and infos[0].compress_type in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED), "zip shape")
                with z.open(infos[0]) as f:
                    copy_checked(f, member, compressed)
            member.seek(0)
            owned = Path(tmp) / "verified.tar"
            with gzip.GzipFile(fileobj=member) as f, owned.open("xb") as out:
                copy_checked(f, out, archive)
                out.flush()
                os.fsync(out.fileno())
            os.link(str(owned), str(dst))  # atomic, never replace a file or a symlink


ASSETS = {"cangshuo-backend.zip", "cangshuo-admin.zip", "cangshuo-h5.zip", "release-manifest.json"}


def restore_assets(stream, stage, outer, files):
    expected = {r["name"]: r for r in files}
    need(len(files) == 4 and set(expected) == ASSETS, "release asset names")
    for name, r in expected.items():
        record(r, name)
        need(not os.path.lexists(str(stage / name)), "asset already present")
    total, _, free = shutil.disk_usage(str(stage))
    need(free - outer["size"] - sum(r["size"] for r in files) > total * .15, "space")
    with tempfile.TemporaryDirectory(prefix=".direct-", dir=str(stage)) as tmp:
        with tempfile.TemporaryFile(dir=tmp) as wrapped:
            copy_checked(stream, wrapped, outer)
            wrapped.seek(0)
            with zipfile.ZipFile(wrapped) as z:
                names = z.namelist()
                need(len(names) == len(set(names)) and set(names) == ASSETS | {"image-transfer.json", "SHA256SUMS"},
                     "candidate member set")
                for name, r in expected.items():
                    need(z.getinfo(name).file_size == r["size"], "asset size")
                    with z.open(name) as src, (Path(tmp) / name).open("xb") as dst:
                        copy_checked(src, dst, r)
                        dst.flush()
                        os.fsync(dst.fileno())
        # Stage lock held. Never replace, and leave manifest until last as completion marker.
        for name in sorted(expected):
            os.link(str(Path(tmp) / name), str(stage / name))


# Fixed, separately accepted 520 baseline. Never inspect a tag or scan customer directories.
BASE_VERSION = "1.47.0"
BASE_HEAD = "f8df9d37cd52afb7cdd5cd2ee866e485eed08cbe"
BASE_PINS = "f8d80d666935a55b3547d6e606eaa3a245bc64b4e103adf588ce7bb71c9fe1e6"
BASE_TAR = "1a65cbc80341cac407d91b4fd060f36089074352725a4caec3faff1b9536b48b"


def digest(src, size):
    h = hashlib.sha256()
    while size:
        b = src.read(min(BLOCK, size))
        need(b, "short input")
        h.update(b)
        size -= len(b)
    return h.hexdigest()


def layer_spans(t):
    """Physical payload offsets, not diff_ids (docker save can store compressed OCI blobs)."""
    rows = json.loads(t.extractfile("manifest.json").read().decode("utf-8"))
    for name in {n for row in rows for n in row["Layers"]}:
        m = t.getmember(name)
        if m.isfile() and m.size:
            yield m.offset_data, m.size


def check_segments(t):
    rows = t["segments"]
    need(type(rows) is list and 0 < len(rows) <= 512, "invalid segment count")
    raw = wire = 0
    for kind, n, h, z, g in rows:
        need(kind in ("meta", "layer") and type(n) is int and 0 < n <= MAX
             and type(z) is int and 0 < z <= MAX
             and re.fullmatch("[0-9a-f]{64}", h) and re.fullmatch("[0-9a-f]{64}", g), "segment pin")
        raw += n
        wire += z
    need(raw == record(t["archive"], "images.tar")["size"] and
         wire == record(t["compressed"], "images.tar.gz")["size"], "incomplete segment map")
    return rows


def canonical_sha(obj):
    # Exactly frozen_candidate.dump (also used for direct-receipt.json).
    return hashlib.sha256((json.dumps(obj, indent=2, sort_keys=True) + "\n").encode("ascii")).hexdigest()


def bind_delta(req, pins):
    proof = req["delta"]
    r, t = proof["receipt"], proof["transfer"]
    need(canonical_sha(r) == pins["qaSha256"] and
         canonical_sha(t) == r["metadataSha256"]["image-transfer.json"], "unbound transfer evidence")
    a = r["artifacts"]["images"]
    need(r["commit"] == t["commit"] == req["commit"] and r["version"] == t["version"] == req["version"]
         and r["runId"] == t["runId"] and r["runAttempt"] == t["runAttempt"]
         and req["outer"] == dict(name="artifact.zip", size=a["size"], sha256=a["sha256"])
         and req["archive"] == t["archive"] and req["compressed"] == t["compressed"], "transfer pin drift")
    return check_segments(t)


def private_directory(path):
    need(path.resolve() == path, "symlinked directory")
    for p in [path] + list(path.parents):
        s = p.lstat()
        need(stat.S_ISDIR(s.st_mode) and s.st_uid == 0 and not s.st_mode & 0o022, "untrusted ancestor")
    need(stat.S_IMODE(path.stat().st_mode) == 0o700, "stage mode")


def baseline(pins):
    d = PARENT / ("retry-stage-%s-%s" % (BASE_VERSION, BASE_HEAD[:8]))
    private_directory(d)
    for n in ("pins.json", "cloud-images.tar"):
        s = (d / n).lstat()
        need(stat.S_ISREG(s.st_mode) and s.st_uid == 0 and not s.st_mode & 0o022, "untrusted seed")
    need((d / "pins.json").stat().st_size <= BLOCK, "oversized baseline pins")
    old = (d / "pins.json").read_bytes()
    need(hashlib.sha256(old).hexdigest() == BASE_PINS and pins["oldHead"] == BASE_HEAD, "baseline identity")
    p = json.loads(old.decode("utf-8"))
    need(p["version"] == BASE_VERSION and p["head"] == BASE_HEAD and p["inputs"]["cloud-images.tar"] == BASE_TAR
         and p["newIds"] == pins["oldIds"], "baseline image IDs")
    return d / "cloud-images.tar"


def ranged(url, start, size, total):
    need(0 <= start < start+size <= total, "range bounds")
    r = urllib.request.Request(safe_url(url), headers={"Range": "bytes=%d-%d" % (start, start+size-1),
                                                       "Accept-Encoding": "identity"})
    f = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect()).open(r, timeout=90)
    try:
        need(f.status == 206 and f.headers.get("Content-Range") == "bytes %d-%d/%d" % (start, start+size-1, total)
             and int(f.headers.get("Content-Length", "-1")) == size
             and f.headers.get("Content-Encoding", "identity") == "identity", "range not supported")
        return f
    except BaseException:
        f.close()
        raise


def zip_offset(req, fetch):
    # The level-0 upload normally has one STORED local entry. Never assume a fixed ZIP offset:
    # data-descriptor/ZIP64 extras are possible. An unsupported wrapper uses the full path.
    name = b"images.tar.gz"
    size = req["outer"]["size"]
    with fetch(req["url"], 0, 30+len(name), size) as f:
        raw = f.read(30+len(name))
    magic, _, flags, method, _, _, _, _, _, ns, nx = struct.unpack("<4s5H3I2H", raw[:30])
    offset = 30+ns+nx
    need(magic == b"PK\x03\x04" and flags & ~(0x800 | 8) == 0 and method == 0 and
         ns == len(name) and raw[30:] == name and offset+req["compressed"]["size"] <= size, "unsupported zip wrapper")
    return offset


def exact_chunks(src, n):
    while n:
        b = src.read(min(n, BLOCK))
        need(b, "truncated stream")
        n -= len(b)
        yield b


def rebuild(req, stage, seed_path, seed_sha, rows, fetch):
    total, _, free = shutil.disk_usage(str(stage))
    need(free - req["archive"]["size"] - max(row[3] for row in rows) > total*.15, "space")
    wanted = {(r[1], r[2]) for r in rows if r[0] == "layer"}
    sizes = {n for n, h in wanted}
    with seed_path.open("rb") as seed, tempfile.TemporaryDirectory(prefix=".direct-", dir=str(stage)) as tmp:
        need(digest(seed, os.fstat(seed.fileno()).st_size) == seed_sha, "seed archive mismatch")
        seed.seek(0)
        cached = {}
        with tarfile.open(fileobj=seed, mode="r:") as t:
            for off, n in layer_spans(t):
                if n in sizes:
                    seed.seek(off)
                    k = (n, digest(seed, n))
                    if k in wanted:
                        cached[k] = off
        need(cached, "no matching seed layers")
        start = zip_offset(req, fetch)
        owned = Path(tmp) / "verified.tar"
        with owned.open("xb") as dst:
            for local, group in itertools.groupby(rows, lambda r: r[0] == "layer" and (r[1], r[2]) in cached):
                group = list(group)
                zlen = sum(r[3] for r in group)
                if local:
                    for _, n, h, _, _ in group:
                        seed.seek(cached[n, h])
                        for b in exact_chunks(seed, n):
                            dst.write(b)
                else:
                    # Coalesce adjacent misses (including TAR metadata); verify each frame before use.
                    with fetch(req["url"], start, zlen, req["outer"]["size"]) as src:
                        for _, n, h, z, g in group:
                            with tempfile.TemporaryFile(dir=tmp) as member:
                                sha = hashlib.sha256()
                                for b in exact_chunks(src, z):
                                    sha.update(b)
                                    member.write(b)
                                need(sha.hexdigest() == g, "frame digest mismatch")
                                member.seek(0)
                                with gzip.GzipFile(fileobj=member) as f:
                                    copy_checked(f, dst, dict(size=n, sha256=h))
                        need(not src.read(1), "long range")
                start += zlen
            dst.flush()
            os.fsync(dst.fileno())
        with owned.open("rb") as f:
            need(owned.stat().st_size == req["archive"]["size"] and
                 digest(f, owned.stat().st_size) == req["archive"]["sha256"], "rebuilt archive mismatch")
        os.link(str(owned), str(stage / "cloud-images.tar"))


    hits = [r for r in rows if r[0] == "layer" and (r[1], r[2]) in cached]
    return dict(reusedLayers=len(hits), reusedArchiveBytes=sum(r[1] for r in hits),
                fetchedLayers=sum(r[0] == "layer" for r in rows)-len(hits))


@contextlib.contextmanager
def counted(response, counts, key):
    # HTTP body bytes actually consumed, including partial attempts before full fallback.
    class Reader:
        def read(self, size=-1):
            data = response.read(size)
            counts[key] += len(data)
            return data
    with response:
        yield Reader()


def receive_images(req, stage, pins):
    need(not os.path.lexists(str(stage / "cloud-images.tar")), "image already present")
    stats = dict(mode="full", rangeBodyBytes=0, fullBodyBytes=0, reusedLayers=0, reusedArchiveBytes=0)
    if "delta" in req:
        # Reject forged proof before considering the independent full fallback.
        rows = bind_delta(req, pins)
        def fetch(*args):
            return counted(ranged(*args), stats, "rangeBodyBytes")
        try:
            hits = rebuild(req, stage, baseline(pins), BASE_TAR, rows, fetch)
            stats.update(hits, mode="delta")
            return stats
        except (OSError, ValueError, tarfile.TarError, EOFError, http.client.HTTPException, struct.error):
            stats["mode"] = "full-fallback"
    with counted(download(req["url"]), stats, "fullBodyBytes") as src:
        restore(src, stage, req["outer"], req["compressed"], req["archive"])
    return stats


def restore_request(req, stage, pins):
    archive = record(req["archive"], "images.tar")
    record(req["compressed"], "images.tar.gz")
    outer = record(req["outer"], "artifact.zip")
    safe_url(req["url"])
    need(pins["head"] == req["commit"] and pins["version"] == req["version"]
         and pins["inputs"]["cloud-images.tar"] == archive["sha256"], "stage pins disagree")
    if req["kind"] == "assets":
        files = req["files"]
        need(len(files) == 4 and {r["name"] for r in files} == ASSETS
             and all(pins["inputs"].get(r["name"]) == r["sha256"] for r in files), "stage asset pins")
        with download(req["url"]) as src:
            restore_assets(src, stage, outer, files)
        result = {"files": files}
    else:
        need(req["kind"] == "images", "transfer mode")
        stats = receive_images(req, stage, pins)
        result = dict(archive, name="cloud-images.tar")
        if req.get("report") is True:
            result = {"archive": result, "transfer": stats}
    return result


def receive(req):
    import fcntl
    need(os.geteuid() == 0, "root required")
    os.umask(0o077)
    head = req["commit"]
    need(re.fullmatch("[0-9a-f]{40}", head) and req["version"] == "1.48.0", "release identity")
    stage = PARENT / ("retry-stage-1.48.0-" + head[:8])
    need(req["stage"] == str(stage) and stage.resolve() == stage, "stage path")
    private_directory(stage)
    fd = os.open(str(stage), os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        p = stage / "pins.json"
        s = p.lstat()
        need(stat.S_ISREG(s.st_mode) and s.st_uid == 0 and not s.st_mode & 0o022
             and s.st_size <= BLOCK, "stage pins")
        pins = json.loads(p.read_bytes().decode("utf-8"))
        result = restore_request(req, stage, pins)
        os.fsync(fd)
    finally:
        os.close(fd)
    return result


if __name__ == "__main__":
    try:
        payload = sys.stdin.buffer.read(262145)
        need(len(payload) <= 262144, "oversize request")
        print(json.dumps(receive(json.loads(payload.decode("utf-8"))), sort_keys=True))
    except Exception:
        # urllib and low-level HTTP exceptions can contain the entire bearer URL.
        sys.exit("direct pull refused; no URL diagnostics (check pins, space, expiry and stage)")
