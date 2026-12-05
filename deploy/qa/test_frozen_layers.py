"""Offline deterministic transport exercise: python -B deploy/qa/test_frozen_layers.py --measure"""
import copy
import gzip
import hashlib
import io
import json
from pathlib import Path
import stat
import sys
import tarfile
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import frozen_candidate as fc
import frozen_pull as fp


def make_image(path, generation):
    """Three Docker-save rows, shared blob names, gzip OCI and legacy raw payloads."""
    def add(t, name, data):
        i = tarfile.TarInfo(name)
        i.size = len(data)
        t.addfile(i, io.BytesIO(data))

    def zipped(raw):
        f = io.BytesIO()
        with gzip.GzipFile(fileobj=f, mode="wb", mtime=0) as g:
            g.write(raw)
        return f.getvalue()

    def content(label, size):
        return hashlib.shake_256(label.encode()).digest(size)

    with tarfile.open(path, "w") as t:
        rows = []
        names = {}
        diff = {}
        for part, raw in (("shared", content("shared", 1 << 20)), ("runtime", content("jre", 1 << 19)),
                          ("app", content("jar"+generation, 1 << 17)), ("ui", content("ui"+generation, 1 << 16))):
            # Valid layer TAR payload; retain the OCI gzip bytes as stored rather than re-compress.
            buf = io.BytesIO()
            with tarfile.open(fileobj=buf, mode="w") as layer:
                add(layer, part, raw)
            data = buf.getvalue()
            diff[part] = "sha256:" + hashlib.sha256(data).hexdigest()
            if part != "app":
                data = zipped(data)
            names[part] = "blobs/sha256/" + hashlib.sha256(data).hexdigest()
            add(t, names[part], data)
        for k, layers in (("backend", ["shared", "runtime", "app"]), ("admin", ["shared", "ui"]),
                          ("h5", ["shared", "ui"])):
            cfg = json.dumps(dict(architecture="amd64", os="linux", rootfs=dict(type="layers",
                                 diff_ids=[diff[p] for p in layers]), config=dict(Labels={"part": k}))).encode()
            name = "blobs/sha256/" + hashlib.sha256(cfg).hexdigest()
            add(t, name, cfg)
            rows.append(dict(Config=name, RepoTags=["kk-520-%s:%s" % (k, generation)],
                             Layers=[names[p] for p in layers]))
        add(t, "manifest.json", json.dumps(rows).encode())


def wrapper(path, method=zipfile.ZIP_STORED):
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w") as z:
        info = zipfile.ZipInfo("images.tar.gz", date_time=(2000, 1, 1, 0, 0, 0))
        info.compress_type = method
        info.extra = b"\xfe\xca\x04\x00test"  # must not assume local entry offset 43
        z.writestr(info, path.read_bytes())
    return data.getvalue()


class Layers(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.old, self.tar, self.gz = [self.root/n for n in ("old.tar", "images.tar", "images.tar.gz")]
        make_image(self.old, "old")
        make_image(self.tar, "new")
        self.base_sha = fc.pin(self.old)["sha256"]
        self.stage = self.root / "stage"
        self.stage.mkdir()
        segments = fc.pack_frames(self.tar, self.gz)
        self.data = wrapper(self.gz)
        t = dict(commit="a"*40, version=fc.V, runId=12, runAttempt=1, archive=fc.pin(self.tar),
                 compressed=fc.pin(self.gz), segments=segments)
        fc.dump(self.root/fc.IM, t)
        outer = dict(id=42, size=len(self.data), sha256=hashlib.sha256(self.data).hexdigest())
        receipt = dict(commit=t["commit"], version=fc.V, runId=12, runAttempt=1, artifacts=dict(images=outer),
                       metadataSha256={fc.IM: fc.pin(self.root/fc.IM)["sha256"]})
        fc.dump(self.root/"direct-receipt.json", receipt)
        self.pins = dict(qaSha256=fc.pin(self.root/"direct-receipt.json")["sha256"], head=t["commit"],
                         version=t["version"], inputs={"cloud-images.tar": t["archive"]["sha256"]})
        self.req = dict(commit=t["commit"], version=t["version"], archive=t["archive"], compressed=t["compressed"],
                        kind="images", url="https://test.blob.core.windows.net/fixture",
                        outer=dict(name="artifact.zip", size=outer["size"], sha256=outer["sha256"]),
                        delta=dict(receipt=receipt, transfer=t))
        self.ranges = []

    def run_images(self, ranges=None, full=None, seed=None, operator=False):
        def fetch(url, start, n, total):
            self.assertEqual(total, len(self.data))
            self.ranges.append((start, start+n))
            return io.BytesIO(self.data[start:start+n])
        with patch.object(fp, "baseline", return_value=self.old), patch.object(fp, "BASE_TAR", seed or self.base_sha), \
                patch.object(fp, "ranged", side_effect=ranges or fetch), \
                patch.object(fp, "download", side_effect=full or (lambda url: self.fail("unexpected full download"))):
            return (fp.restore_request if operator else fp.receive_images)(self.req, self.stage, self.pins)

    def test_only_missing_bytes_and_reproducible_frames(self):
        path = self.root/"second.gz"
        rows = fc.pack_frames(self.tar, path)
        self.assertEqual(rows, self.req["delta"]["transfer"]["segments"])
        self.assertEqual(path.read_bytes(), self.gz.read_bytes())
        self.assertEqual(gzip.decompress(path.read_bytes()), self.tar.read_bytes())
        stats = self.run_images()
        self.assertEqual((stats["mode"], stats["reusedLayers"], stats["fetchedLayers"]), ("delta", 2, 2))
        self.assertEqual(stats["fullBodyBytes"], 0)
        self.assertLess(stats["rangeBodyBytes"], self.req["outer"]["size"] // 4)
        self.assertEqual(sum(b-a for a, b in self.ranges), stats["rangeBodyBytes"])
        offset = 30 + len("images.tar.gz") + 8
        cached = set()
        with tarfile.open(self.old, "r:") as t, self.old.open("rb") as f:
            for start, n in fp.layer_spans(t):
                f.seek(start)
                cached.add(fp.digest(f, n))
        for kind, _, h, z, _ in rows:
            if kind == "layer" and h in cached:
                self.assertTrue(all(b <= offset or a >= offset+z for a, b in self.ranges))
            offset += z
        self.assertEqual((self.stage/"cloud-images.tar").read_bytes(), self.tar.read_bytes())
        with self.assertRaisesRegex(ValueError, "already present"):
            self.run_images()

    def test_receipt_or_segment_or_run_or_outer_drift_no_network(self):
        original = self.req
        for target, key, value in (("receipt", "runAttempt", 2), ("transfer", "segments", []),
                                   ("transfer", "commit", "b"*40), ("outer", "sha256", "c"*64)):
            self.req = copy.deepcopy(original)
            (self.req["outer"] if target == "outer" else self.req["delta"][target])[key] = value
            with self.assertRaises(ValueError):
                self.run_images(ranges=lambda *a: self.fail("unbound range"))
            self.assertEqual(list(self.stage.iterdir()), [])

    def test_seed_or_range_or_one_bad_frame_uses_only_verified_full(self):
        def refused(*args):
            raise ValueError("HTTP 200 instead of 206")
        def corrupt(url, off, n, total):
            data = self.data[off:off+n]
            return io.BytesIO(data if off == 0 else bytes([data[0] ^ 11])+data[1:])
        for fetch, seed in ((refused, None), (corrupt, None), (None, "0"*64)):
            stats = self.run_images(ranges=fetch, seed=seed, full=lambda _: io.BytesIO(self.data))
            self.assertEqual(stats["mode"], "full-fallback")
            self.assertEqual(stats["fullBodyBytes"], len(self.data))
            dst = self.stage/"cloud-images.tar"
            self.assertEqual(dst.read_bytes(), self.tar.read_bytes())
            dst.unlink()
        with self.assertRaises(ValueError):
            self.run_images(ranges=corrupt, full=lambda _: io.BytesIO(self.data[:-1]+b"!"))
        self.assertEqual(list(self.stage.iterdir()), [])

    def test_original_request_no_ranges_and_deflated_wrapper_fallback(self):
        self.data = wrapper(self.gz, zipfile.ZIP_DEFLATED)
        a = self.req["outer"]
        a.update(size=len(self.data), sha256=hashlib.sha256(self.data).hexdigest())
        r = self.req["delta"]["receipt"]
        r["artifacts"]["images"].update(size=a["size"], sha256=a["sha256"])
        self.pins["qaSha256"] = fp.canonical_sha(r)
        self.assertEqual(self.run_images(full=lambda _: io.BytesIO(self.data))["mode"], "full-fallback")
        (self.stage/"cloud-images.tar").unlink()
        del self.req["delta"]
        self.assertEqual(self.run_images(ranges=lambda *args: self.fail("unexpected range"),
                                        full=lambda _: io.BytesIO(self.data))["mode"], "full")

    def test_operator_v1451_shape_and_optional_metrics(self):
        expected = dict(self.req["archive"], name="cloud-images.tar")
        self.assertEqual(self.run_images(operator=True), expected)
        (self.stage/"cloud-images.tar").unlink()
        self.req["report"] = True
        report = self.run_images(operator=True)
        self.assertEqual(report["archive"], expected)
        self.assertEqual(report["transfer"]["mode"], "delta")
        (self.stage/"cloud-images.tar").unlink()
        self.pins["inputs"]["cloud-images.tar"] = "0"*64
        with self.assertRaisesRegex(ValueError, "stage pins disagree"):
            self.run_images(operator=True, ranges=lambda *a: self.fail("stage drift"))

    def test_baseline_path_old_pins_and_config_ids_not_tags(self):
        from types import SimpleNamespace
        old_dir = self.root / ("retry-stage-%s-%s" % (fp.BASE_VERSION, fp.BASE_HEAD[:8]))
        old_dir.mkdir()
        (old_dir/"cloud-images.tar").write_bytes(self.old.read_bytes())
        old_ids = {"backend": "sha256:" + "a"*64}
        fc.dump(old_dir/"pins.json", {"head": fp.BASE_HEAD, "version": fp.BASE_VERSION, "inputs": {"cloud-images.tar": self.base_sha},
                                     "newIds": old_ids})
        pins = dict(oldHead=fp.BASE_HEAD, oldIds=old_ids)
        # Simulate root-owned POSIX metadata only; both files and digests are real.
        regular = SimpleNamespace(st_mode=stat.S_IFREG | 0o600, st_uid=0)
        with patch.object(fp, "PARENT", self.root), patch.object(fp, "BASE_TAR", self.base_sha), \
                patch.object(fp, "BASE_PINS", fc.pin(old_dir/"pins.json")["sha256"]), \
                patch.object(fp, "private_directory") as checked, patch.object(Path, "lstat", return_value=regular):
            self.assertEqual(fp.baseline(pins), old_dir/"cloud-images.tar")
            checked.assert_called_once_with(old_dir)
            with self.assertRaisesRegex(ValueError, "image IDs"):
                fp.baseline(dict(pins, oldIds={"backend": "kk-520-backend:latest"}))
            (old_dir/"pins.json").write_bytes(b"{}")
            with self.assertRaisesRegex(ValueError, "baseline identity"):
                fp.baseline(pins)

    def test_http_range_checks_status_bounds_and_encoding_before_body(self):
        from unittest.mock import Mock
        for status, interval, length, encoding in [(200, "bytes 2-6/9", 5, "identity"),
                 (206, "bytes 3-7/9", 5, "identity"), (206, "bytes 2-6/9", 4, "identity"),
                 (206, "bytes 2-6/9", 5, "gzip"), (206, "bytes 2-6/9", 5, "identity")]:
            res = Mock(status=status, headers={"Content-Range": interval, "Content-Length": str(length),
                                               "Content-Encoding": encoding})
            with patch.object(fp.urllib.request, "build_opener") as op:
                op.return_value.open.return_value = res
                args = self.req["url"], 2, 5, 9
                if (status, interval, length, encoding) == (206, "bytes 2-6/9", 5, "identity"):
                    self.assertIs(fp.ranged(*args), res)
                else:
                    with self.assertRaises(ValueError):
                        fp.ranged(*args)
                    res.close.assert_called_once()
                res.read.assert_not_called()
                sent = op.return_value.open.call_args[0][0]
                self.assertEqual(sent.get_header("Range"), "bytes=2-6")
                self.assertFalse(sent.has_header("Authorization"))


if __name__ == "__main__":
    if sys.argv[1:] == ["--measure"]:
        case = Layers()
        case.setUp()
        try:
            print(json.dumps(dict(case.run_images(), fixture="offline", archive=case.req["archive"],
                                  fullArtifactBytes=len(case.data), requests=len(case.ranges)), sort_keys=True))
        finally:
            case.doCleanups()
    else:
        unittest.main()
