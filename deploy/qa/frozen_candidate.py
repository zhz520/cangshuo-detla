"""Frozen 520 candidate: CI seals; operator reads evidence or sends a narrowly scoped URL via SSH."""
import argparse
import gzip
import hashlib
import io
import itertools
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.error
import urllib.request
import zipfile

from frozen_pull import BLOCK, check_segments, digest, download, layer_spans, need, record, safe_url

ROOT = Path(__file__).resolve().parents[2]
REPO = "zhz520/cangshuo-detla"
BRANCH = "codex/release-candidate"
V = "1.51.0"
API = "https://api.github.com/repos/" + REPO + "/actions/"
PARTS = ("backend", "admin", "h5")
ZIP = {k: "cangshuo-" + k + ".zip" for k in PARTS}
MF, IM, SUM, BUD = "release-manifest.json", "image-transfer.json", "SHA256SUMS", "budget.json"
EVIDENCE = {MF, IM, SUM, BUD}
CANDIDATE = {MF, IM, SUM, *ZIP.values()}
META_MAX = 1024 ** 2


def read(p):
    return json.loads(p.read_bytes())


def dump(p, data):
    p.write_bytes((json.dumps(data, sort_keys=True, indent=2) + "\n").encode())


def pin(p):
    with p.open("rb") as f:
        return {"name": p.name, "size": p.stat().st_size, "sha256": hashlib.file_digest(f, "sha256").hexdigest()}


def matrix(b):
    keys = set()
    for row in b["samples"]:
        need(type(row["raw"]) is int and 0 < row["raw"] < 650000, "budget exceeded")
        keys.add(tuple(row[k] for k in ("destination", "auth", "theme", "encoding")))
    expected = {(p + ("/login" if a == "anonymous" else "/dashboard"), a, t, e)
                for p, a, t, e in itertools.product(("", "/h5"), ("anonymous", "admin", "cs", "demo"),
                                                    ("default", "dark", "neumorphism"), ("identity", "gzip", "br"))}
    need(b["limit"] == 650000 and keys == expected and len(b["samples"]) == 72, "incomplete budget matrix")


def validate(folder, head, run, attempt):
    m, t = read(folder / MF), read(folder / IM)
    need(m["version"] == t["version"] == V and m["commit"] == t["commit"] == head and m["dirty"] is False
         and m["schemaVersion"] == 1 and t["runId"] == run and t["runAttempt"] == attempt, "manifest identity")
    sums = {}
    for line in (folder / SUM).read_text(encoding="ascii").splitlines():
        h, n = line.split("  ")
        need(n not in sums and re.fullmatch("[0-9a-f]{64}", h), "invalid checksum list")
        sums[n] = h
    need(set(sums) == {*ZIP.values(), MF, IM, BUD, "images.tar", "images.tar.gz"}, "checksum set")
    for n in (MF, IM, BUD):
        need(pin(folder / n)["sha256"] == sums[n], "metadata digest")
    for k, n in (("archive", "images.tar"), ("compressed", "images.tar.gz")):
        need(record(t[k], n)["sha256"] == sums[n], "transport digest")
    need(len(m["assets"]) == 3 and {r["component"] for r in m["assets"]} == set(PARTS)
         and set(t["images"]) == set(PARTS), "component set")
    for r in m["assets"]:
        k = r["component"]
        need(r["name"] == ZIP[k] and sums[r["name"]] == r["sha256"] and type(r["size"]) is int
             and 0 < r["size"] < 2**31, "asset pin")
        i = t["images"][k]
        need(i["tag"] == "kk-520-%s:%s-%s" % (k, V, head[:8]) and re.fullmatch("sha256:[0-9a-f]{64}", i["id"])
             and re.fullmatch("[0-9a-f]{64}", i["build"]), "image identity")
    check_segments(t)
    matrix(read(folder / BUD))
    return t


def pack_frames(archive, compressed):
    """Concatenated RFC 1952 members: ordinary full gzip OR individually pinned ranges.
    Keep docker save headers, padding and trailing bytes verbatim, not an equivalent re-tar.
    """
    with tarfile.open(archive, "r:") as t:
        spans = sorted(set(layer_spans(t)))
    end = archive.stat().st_size
    # Only layer payloads are seedable; all other TAR bytes travel as metadata frames.
    pieces, start = [], 0
    for offset, size in spans:
        need(0 <= start <= offset < offset + size <= end, "overlapping layers")
        if offset > start:
            pieces.append(("meta", offset-start))
        pieces.append(("layer", size))
        start = offset+size
    if start < end:
        pieces.append(("meta", end-start))
    rows = []
    with archive.open("rb") as src, compressed.open("xb+") as dst:
        for kind, size in pieces:
            left, raw, begin = size, hashlib.sha256(), dst.tell()
            with gzip.GzipFile(filename="", fileobj=dst, mode="wb", compresslevel=1, mtime=0) as frame:
                while left:
                    b = src.read(min(BLOCK, left))
                    need(b, "short archive")
                    left -= len(b)
                    raw.update(b)
                    frame.write(b)
            count = dst.tell()-begin
            dst.seek(begin)
            rows.append([kind, size, raw.hexdigest(), count, digest(dst, count)])
    return rows


def seal(args):
    head = os.environ["GITHUB_SHA"]
    out, ev = args.out, args.evidence
    run, attempt = (int(os.environ[k]) for k in ("GITHUB_RUN_ID", "GITHUB_RUN_ATTEMPT"))
    m = read(out / MF)
    need(re.fullmatch("[a-f0-9]{40}", head) and m["commit"] == head, "checkout mismatch")
    images = {}
    with tarfile.open(args.tar, "r:") as tar:
        rows = json.load(tar.extractfile("manifest.json"))
        need(len(rows) == 3, "image count")
        for k in PARTS:
            tag = "kk-520-%s:%s-%s" % (k, V, head[:8])
            row, = [r for r in rows if r["RepoTags"] == [tag]]
            raw = tar.extractfile(row["Config"]).read()
            cfg = json.loads(raw)
            need(cfg["os"] == "linux" and cfg["architecture"] == "amd64"
                 and cfg["config"]["Labels"]["org.opencontainers.image.revision"] == head, "image revision")
            with zipfile.ZipFile(out / ZIP[k]) as z:
                if k == "backend":
                    with z.open("delta-admin.jar") as f:
                        build = hashlib.file_digest(f, "sha256").hexdigest()
                else:
                    meta = json.loads(z.read("cangshuo-version.json"))
                    original = read(ROOT / ("delta-admin-ui" if k == "admin" else "delta-h5") / "dist/cangshuo-version.json")
                    need(meta == original and meta["version"] == V and meta["component"] == k, "image build mismatch")
                    build = meta["buildId"]
            images[k] = dict(id="sha256:" + hashlib.sha256(raw).hexdigest(), tag=tag, build=build)
    frames = pack_frames(args.tar, args.gzip)
    t = dict(segments=frames, commit=head, version=V, runId=run, runAttempt=attempt, images=images,
             archive=pin(args.tar), compressed=pin(args.gzip))
    dump(out / IM, t)
    pins = [pin(out / n) for n in (*ZIP.values(), MF, IM)] + [t["archive"], t["compressed"], pin(ev / BUD)]
    (out / SUM).write_bytes("".join(r["sha256"] + "  " + r["name"] + "\n" for r in pins).encode("ascii"))
    for n in (MF, IM, SUM):
        shutil.copyfile(out / n, ev / n)
    validate(ev, head, run, attempt)
    need({p.name for p in out.iterdir() if not p.name.startswith(".")} == CANDIDATE
         and {p.name for p in ev.iterdir()} == EVIDENCE, "unexpected artifact member")


def token():
    env = {k: v for k, v in os.environ.items() if "TRACE" not in k.upper()}
    if env.get("GH_TOKEN"):
        return env["GH_TOKEN"]
    p = subprocess.run(["git", "-c", "credential.interactive=never", "credential", "fill"],
                       input="protocol=https\nhost=github.com\npath=" + REPO + ".git\n\n",
                       cwd=ROOT, env=dict(env, GIT_TERMINAL_PROMPT="0", GCM_INTERACTIVE="never"),
                       text=True, capture_output=True, timeout=40, check=True)
    return dict(line.split("=", 1) for line in p.stdout.splitlines() if "=" in line)["password"]


class StopRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


class GitHub:
    def __init__(self):
        self.secret = token()
        self.http = urllib.request.build_opener(urllib.request.ProxyHandler({}), StopRedirect())

    def request(self, path, location=False):
        req = urllib.request.Request(API + path, headers={"User-Agent": "delta-frozen", "Accept": "application/vnd.github+json"})
        req.add_unredirected_header("Authorization", "Bearer " + self.secret)
        try:
            with self.http.open(req, timeout=45) as f:
                need(not location, "expected signed redirect")
                return json.load(f)
        except urllib.error.HTTPError as e:
            with e:
                if location and e.code == 302:
                    return safe_url(e.headers["Location"])
                raise ValueError("GitHub HTTP %d" % e.code) from None

    def url(self, artifact):
        return self.request("artifacts/%d/zip" % artifact["id"], True)


def lookup(api, args):
    attempts = {}
    for workflow, rid, jobs in (("frozen-release", args.run, {"candidate"}),
                                ("ci", args.ci, {"validate", "vue-h5-preview"})):
        path = "runs/%d" % rid
        r = api.request(path)
        need(r["id"] == rid and r["head_sha"] == args.sha and r["head_branch"] == BRANCH
             and r["path"] == ".github/workflows/%s.yml" % workflow
             and r["head_repository"]["full_name"] == REPO and r["event"] == "push"
             and r["status"] == "completed" and r["conclusion"] == "success", "run binding or conclusion")
        attempts[workflow] = int(r["run_attempt"])
        js = api.request(path + "/attempts/%d/jobs?per_page=100" % attempts[workflow])
        need(js["total_count"] == len(js["jobs"]) == len(jobs) and {j["name"] for j in js["jobs"]} == jobs
             and all(j["conclusion"] == "success" for j in js["jobs"]), "job gate")
    items = api.request("runs/%d/artifacts?per_page=100" % args.run)
    need(len(items["artifacts"]) == items["total_count"] == 3, "artifact set")
    result = {}
    for k in ("candidate", "images", "evidence"):
        a, = [x for x in items["artifacts"] if x["name"] == "frozen-%s-%s" % (k, args.sha)]
        need(a["expired"] is False and a["workflow_run"]["id"] == args.run and a["workflow_run"]["head_sha"] == args.sha
             and re.fullmatch("sha256:[0-9a-f]{64}", a["digest"]), "artifact source")
        result[k] = {"id": a["id"], "size": a["size_in_bytes"], "sha256": a["digest"][7:]}
    return dict(commit=args.sha, version=V, runId=args.run, ciId=args.ci, runAttempt=attempts["frozen-release"],
                ciAttempt=attempts["ci"], artifacts=result)


def prepare(api, args, receipt):
    folder = args.out
    need(not folder.exists() and (os.name != "nt" or folder.resolve().drive.lower() == "d:"), "new D: output required")
    folder.parent.mkdir(parents=True, exist_ok=True)
    a = receipt["artifacts"]["evidence"]
    need(0 < a["size"] <= META_MAX, "evidence size")
    with download(api.url(a)) as f:
        data = f.read(META_MAX + 1)
    need(len(data) == a["size"] and hashlib.sha256(data).hexdigest() == a["sha256"], "evidence API digest")
    with tempfile.TemporaryDirectory(dir=folder.parent) as tmp:
        stage = Path(tmp) / "evidence"
        stage.mkdir()
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            need(set(z.namelist()) == EVIDENCE and len(z.infolist()) == len(EVIDENCE), "evidence members")
            for i in z.infolist():
                need(0 < i.file_size <= META_MAX, "metadata size")
                (stage / i.filename).write_bytes(z.read(i))
        validate(stage, args.sha, args.run, receipt["runAttempt"])
        receipt["metadataSha256"] = {n: pin(stage / n)["sha256"] for n in EVIDENCE}
        dump(stage / "direct-receipt.json", receipt)
        stage.rename(folder)


def pull(api, args, receipt):
    saved = read(args.out / "direct-receipt.json")
    receipt["metadataSha256"] = {n: pin(args.out / n)["sha256"] for n in EVIDENCE}
    need(saved == receipt, "prepared evidence or current run changed")
    # Rebind local metadata to the independent Actions digest (do not trust a rewritten local receipt).
    with tempfile.TemporaryDirectory(dir=args.out.parent) as tmp:
        from copy import copy
        fresh = copy(args)
        fresh.out = Path(tmp) / "current"
        prepare(api, fresh, receipt.copy())
        need(read(fresh.out / "direct-receipt.json") == saved, "evidence recheck")
    t = validate(args.out, args.sha, args.run, receipt["runAttempt"])
    need(re.fullmatch("[A-Za-z0-9][A-Za-z0-9_.@-]{0,127}", args.ssh_host), "SSH alias")
    stage = "/opt/apps/520/releases/retry-stage-%s-%s" % (V, args.sha[:8])
    need(args.stage == stage, "stage binding")
    images = args.command == "pull"
    a = receipt["artifacts"]["images" if images else "candidate"]
    req = dict(commit=args.sha, version=V, stage=stage, outer=dict(name="artifact.zip", size=a["size"], sha256=a["sha256"]),
               url=api.url(a), kind="images" if images else "assets", archive=t["archive"], compressed=t["compressed"])
    if images and not getattr(args, "full", False):
        req["delta"] = {"receipt": saved, "transfer": t}
    assets = read(args.out / MF)["assets"]
    req["files"] = [{k: r[k] for k in ("name", "size", "sha256")} for r in assets] + [pin(args.out / MF)]
    # Even a site-wide SSH SendEnv wildcard must not forward GitHub/CI credentials.
    ssh_env = {k: v for k, v in os.environ.items() if k.upper() in {
        "PATH", "SYSTEMROOT", "WINDIR", "USERPROFILE", "HOME", "SSH_AUTH_SOCK", "TEMP", "TMP", "TMPDIR"}}
    res = subprocess.run(["ssh", "-T", "-oBatchMode=yes", "-oStrictHostKeyChecking=yes", "-oClearAllForwardings=yes",
                          "-oForwardAgent=no", args.ssh_host, "sudo -n python3 -IB /usr/local/sbin/delta-frozen-pull"],
                         env=ssh_env, input=json.dumps(req).encode(), stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=1800)
    need(res.returncode == 0, "remote verification failed")
    expected = dict(t["archive"], name="cloud-images.tar") if images else {"files": req["files"]}
    need(json.loads(res.stdout) == expected, "remote receipt mismatch")
    print(json.dumps(expected, sort_keys=True))


def main():
    p = argparse.ArgumentParser(description=__doc__)
    sub = p.add_subparsers(dest="command", required=True)
    s = sub.add_parser("seal")
    for k in ("out", "tar", "gzip", "evidence"):
        s.add_argument("--" + k, type=Path, required=True)
    for op in ("prepare", "pull", "pull-assets"):
        s = sub.add_parser(op)
        s.add_argument("--sha", required=True)
        for k in ("ci", "run"):
            s.add_argument("--" + k, type=int, required=True)
        s.add_argument("--out", required=True, type=Path)
        if op == "pull":
            s.add_argument("--full", action="store_true", help="skip the verified previous-520 seed")
        if op != "prepare":
            for k in ("stage", "ssh-host"):
                s.add_argument("--" + k, required=True)
    args = p.parse_args()
    if args.command == "seal":
        seal(args)
    else:
        need(re.fullmatch("[0-9a-f]{40}", args.sha) and args.run > 0 and args.ci > 0, "release identity")
        api = GitHub()
        receipt = lookup(api, args)
        (prepare if args.command == "prepare" else pull)(api, args, receipt)


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        # No secrets, response bodies, URLs, signed query strings or remote stderr.
        print("frozen candidate refused (%s)" % type(exc).__name__, file=sys.stderr)
        sys.exit(1)
