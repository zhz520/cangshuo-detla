"""520 transport only. Standalone Python 3.6+ stdlib; one private JSON request on stdin."""
import gzip
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import sys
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


def receive(req):
    import fcntl
    need(os.geteuid() == 0, "root required")
    os.umask(0o077)
    head = req["commit"]
    need(re.fullmatch("[0-9a-f]{40}", head) and req["version"] == "1.45.1", "release identity")
    stage = PARENT / ("retry-stage-1.45.1-" + head[:8])
    need(req["stage"] == str(stage) and stage.resolve() == stage, "stage path")
    for p in [stage] + list(stage.parents):
        s = p.lstat()
        need(stat.S_ISDIR(s.st_mode) and s.st_uid == 0 and not s.st_mode & 0o022, "untrusted ancestor")
    need(stat.S_IMODE(stage.stat().st_mode) == 0o700, "stage mode")
    archive = record(req["archive"], "images.tar")
    compressed = record(req["compressed"], "images.tar.gz")
    outer = record(req["outer"], "artifact.zip")
    safe_url(req["url"])
    fd = os.open(str(stage), os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        p = stage / "pins.json"
        s = p.lstat()
        need(stat.S_ISREG(s.st_mode) and s.st_uid == 0 and not s.st_mode & 0o022
             and s.st_size <= BLOCK, "stage pins")
        pins = json.loads(p.read_bytes().decode("utf-8"))
        need(pins["head"] == head and pins["version"] == req["version"]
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
            with download(req["url"]) as src:
                restore(src, stage, outer, compressed, archive)
            result = dict(archive, name="cloud-images.tar")
        os.fsync(fd)
    finally:
        os.close(fd)
    return result


if __name__ == "__main__":
    try:
        payload = sys.stdin.buffer.read(65537)
        need(len(payload) <= 65536, "oversize request")
        print(json.dumps(receive(json.loads(payload.decode("utf-8"))), sort_keys=True))
    except Exception:
        # urllib and low-level HTTP exceptions can contain the entire bearer URL.
        sys.exit("direct pull refused; no URL diagnostics (check pins, space, expiry and stage)")
