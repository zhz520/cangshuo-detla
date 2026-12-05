import ast
import contextlib
import hashlib
import io
import itertools
import json
import os
from pathlib import Path
import subprocess
import sys
import tarfile
import tempfile
from types import SimpleNamespace as NS
import unittest
from unittest.mock import Mock, patch
import zipfile

import frozen_candidate as fc
import frozen_pull as fp


HEAD = "a" * 40


def blob(data, name):
    return dict(name=name, size=len(data), sha256=hashlib.sha256(data).hexdigest())


def zipped(parts):
    f = io.BytesIO()
    with zipfile.ZipFile(f, "w", zipfile.ZIP_DEFLATED) as z:
        for k, v in parts.items():
            z.writestr(k, v)
    return f.getvalue()


class Frozen(unittest.TestCase):
    def setUp(self):
        t = tempfile.TemporaryDirectory()
        self.addCleanup(t.cleanup)
        self.root = r = Path(t.name)
        self.out = out = r / "candidate"
        self.ev = ev = r / "evidence"
        out.mkdir()
        ev.mkdir()
        samples = [dict(destination=p + ("/login" if a == "anonymous" else "/dashboard"), auth=a, theme=t,
                        encoding=e, raw=123) for p, a, t, e in itertools.product(("", "/h5"),
                          ("anonymous", "admin", "cs", "demo"), ("default", "dark", "neumorphism"),
                          ("br", "gzip", "identity"))]
        fc.dump(ev / fc.BUD, dict(limit=650000, samples=samples))
        self.tar = r / "images.tar"
        self.gz = r / "images.tar.gz"
        rows = []

        def member(tar, n, data):
            i = tarfile.TarInfo(n)
            i.size = len(data)
            tar.addfile(i, io.BytesIO(data))

        with tarfile.open(self.tar, "w") as tar:
            for k in fc.PARTS:
                name = k + ".json"
                cfg = dict(os="linux", architecture="amd64", config=dict(Labels={"org.opencontainers.image.revision": HEAD}))
                member(tar, name, json.dumps(cfg).encode())
                rows.append(dict(RepoTags=["kk-520-%s:%s-%s" % (k, fc.V, HEAD[:8])], Config=name, Layers=[k + "/layer.tar"]))
                member(tar, k + "/layer.tar", ("layer-" + k).encode() * 256)
                if k == "backend":
                    parts = {"delta-admin.jar": b"build"}
                else:
                    p = r / ("delta-admin-ui" if k == "admin" else "delta-h5") / "dist/cangshuo-version.json"
                    p.parent.mkdir(parents=True)
                    fc.dump(p, dict(version=fc.V, component=k, buildId="b"*64))
                    parts = {p.name: p.read_bytes()}
                (out / fc.ZIP[k]).write_bytes(zipped(parts))
            member(tar, "manifest.json", json.dumps(rows).encode())
        fc.dump(out / fc.MF, dict(commit=HEAD, version=fc.V, dirty=False, schemaVersion=1,
                                  assets=[dict(fc.pin(out / n), component=k) for k, n in fc.ZIP.items()]))
        with patch.object(fc, "ROOT", r), patch.dict(os.environ, GITHUB_SHA=HEAD, GITHUB_RUN_ID="12", GITHUB_RUN_ATTEMPT="2"):
            fc.seal(NS(out=out, evidence=ev, tar=self.tar, gzip=self.gz))
        self.packet = zipped({p.name: p.read_bytes() for p in ev.iterdir()})
        self.images = zipped({self.gz.name: self.gz.read_bytes()})
        self.args = NS(out=r / "local", sha=HEAD, run=12, ci=13, ssh_host="pilot",
                       stage=f"/opt/apps/520/releases/retry-stage-{fc.V}-aaaaaaaa", command="pull")
        self.receipt = dict(commit=HEAD, version=fc.V, runId=12, ciId=13, runAttempt=2, ciAttempt=1,
                            artifacts={k: dict(id=i, size=len(b), sha256=hashlib.sha256(b).hexdigest())
                                       for i, (k, b) in enumerate((("evidence", self.packet), ("images", self.images),
                                                                  ("candidate", b"never local")), 1)})
        self.api = Mock()
        self.api.url.side_effect = lambda a: "https://demo.blob.core.windows.net/x?sig=mock" + str(a["id"])

    def test_only_metadata_local_and_secret_only_in_stdin(self):
        with patch.object(fc, "download", side_effect=lambda url: io.BytesIO(self.packet) if url.endswith("1") else
                          self.fail("binary downloaded locally")), contextlib.redirect_stdout(io.StringIO()):
            fc.prepare(self.api, self.args, self.receipt.copy())
            self.assertEqual({p.name for p in self.args.out.iterdir()}, fc.EVIDENCE | {"direct-receipt.json"})
            self.assertNotIn("sig=", (self.args.out / "direct-receipt.json").read_text())
            for op, full in (("pull", False), ("pull", True), ("pull-assets", False)):
                self.args.full = full
                self.args.command = op
                def ssh(argv, **opts):
                    self.assertNotIn("GH_TOKEN", opts["env"])
                    self.assertNotIn("GITHUB_TOKEN", opts["env"])
                    self.assertNotIn("sig=", " ".join(argv))
                    req = json.loads(opts["input"])
                    self.assertIn("sig=mock", req["url"])
                    if op == "pull" and not full:
                        fp.bind_delta(req, {"qaSha256": fc.pin(self.args.out / "direct-receipt.json")["sha256"]})
                    else:
                        self.assertNotIn("delta", req)
                    result = dict(req["archive"], name="cloud-images.tar") if op == "pull" else {"files": req["files"]}
                    return NS(returncode=0, stdout=json.dumps(result).encode())
                with patch.object(fc.subprocess, "run", side_effect=ssh):
                    fc.pull(self.api, self.args, self.receipt.copy())

    def test_new_attempt_refused(self):
        with patch.object(fc, "download", return_value=io.BytesIO(self.packet)):
            fc.prepare(self.api, self.args, self.receipt.copy())
        with self.assertRaises(ValueError):
            fc.pull(self.api, self.args, dict(self.receipt, runAttempt=3))

    def test_run_job_and_artifact_binding(self):
        def meta(path):
            rid = 12 if path.startswith("runs/12") else 13
            if "/artifacts" in path:
                return dict(total_count=3, artifacts=[
                    dict(id=r["id"], size_in_bytes=r["size"], digest="sha256:"+r["sha256"], expired=False,
                         name="frozen-%s-%s" % (k, HEAD), workflow_run=dict(id=12, head_sha=HEAD))
                    for k, r in self.receipt["artifacts"].items()])
            if "/jobs" in path:
                jobs = ["candidate"] if rid == 12 else ["validate", "vue-h5-preview"]
                return dict(total_count=len(jobs), jobs=[dict(name=n, conclusion="success") for n in jobs])
            return dict(id=rid, path=".github/workflows/%s.yml" % ("frozen-release" if rid == 12 else "ci"),
                        head_branch=fc.BRANCH, event="push", head_repository=dict(full_name=fc.REPO), head_sha=HEAD,
                        status="completed", conclusion="success", run_attempt=2 if rid == 12 else 1)
        self.api.request.side_effect = meta
        self.assertEqual(fc.lookup(self.api, self.args), self.receipt)
        for key, value in (("head_sha", "b"*40), ("conclusion", "failure"), ("event", "pull_request"),
                           ("event", "workflow_dispatch"), ("head_branch", "main")):
            self.api.request.side_effect = lambda p: dict(meta(p), **{key: value}) if p == "runs/13" else meta(p)
            with self.assertRaises(ValueError):
                fc.lookup(self.api, self.args)

    def test_image_roundtrip_refuse_overwrite_and_mismatches(self):
        stage = self.root / "stage"
        stage.mkdir()
        a, c, t = blob(self.images, "artifact.zip"), fc.pin(self.gz), fc.pin(self.tar)
        for pins in ((dict(a, size=a["size"]-1), c, t), (a, dict(c, sha256="a"*64), t),
                     (a, c, dict(t, sha256="a"*64))):
            with self.assertRaises(ValueError):
                fp.restore(io.BytesIO(self.images), stage, *pins)
            self.assertFalse(list(stage.iterdir()))
        fp.restore(io.BytesIO(self.images), stage, a, c, t)
        with self.assertRaises(ValueError):
            fp.restore(io.BytesIO(self.images), stage, a, c, t)
        self.assertEqual((stage / "cloud-images.tar").read_bytes(), self.tar.read_bytes())

    def test_exact_assets_no_overwrite_and_bad_member(self):
        files = [fc.pin(self.out / n) for n in [*fc.ZIP.values(), fc.MF]]
        payload = {n: (self.out / n).read_bytes() for n in fc.CANDIDATE}
        stage = self.root / "stage"
        stage.mkdir()
        for data, pins in ((dict(payload, extra=b"x"), files), (payload, [dict(files[0], sha256="0"*64), *files[1:]])):
            b = zipped(data)
            with self.assertRaises(ValueError):
                fp.restore_assets(io.BytesIO(b), stage, blob(b, "artifact.zip"), pins)
            self.assertFalse(list(stage.iterdir()))
        b = zipped(payload)
        fp.restore_assets(io.BytesIO(b), stage, blob(b, "artifact.zip"), files)
        self.assertEqual({p.name for p in stage.iterdir()}, fp.ASSETS)
        with self.assertRaises(ValueError):
            fp.restore_assets(io.BytesIO(b), stage, blob(b, "artifact.zip"), files)

    def test_budget_missing_duplicate_or_over_limit(self):
        b = fc.read(self.ev / "budget.json")
        for rows in (b["samples"][:-1], b["samples"][:-1]+[b["samples"][0]],
                     [dict(b["samples"][0], raw=650000)]+b["samples"][1:]):
            with self.assertRaises(ValueError):
                fc.matrix(dict(b, samples=rows))

    def test_remote_36_syntax_url_boundary_error_redaction(self):
        script = Path(fp.__file__)
        ast.parse(script.read_text(), feature_version=(3, 6))
        for bad in ("http://demo.blob.core.windows.net", "https://demo.blob.core.windows.net.evil.test",
                    "https://x@demo.blob.core.windows.net", "https://api.github.com", "file:///tmp/x"):
            with self.assertRaises(ValueError):
                fp.safe_url(bad)
        with self.assertRaises(ValueError):
            fp.NoRedirect().redirect_request(None, None, 302, None, None, None)
        r = subprocess.run([sys.executable, "-IB", str(script)], input=b'{"url":"mock-secret"}', capture_output=True)
        self.assertNotEqual(r.returncode, 0)
        self.assertNotIn(b"mock-secret", r.stdout + r.stderr)
