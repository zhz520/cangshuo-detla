"""Release-package checkpoint tests use only synthetic JARs and private test outputs."""
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import package_release as release


class PackageReleaseTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        self.output = root / "out"
        self.sources = {k: root / k for k in release.ASSETS}
        with zipfile.ZipFile(self.sources["backend"], "w") as jar:
            jar.writestr("BOOT-INF/classes/platform/catalog.json", '{"schemaVersion":1,"version":"1.41.0"}')
            jar.writestr("BOOT-INF/classes/fixture.txt", "synthetic backend content")
        for key in ("admin", "h5"):
            tree = self.sources[key]
            tree.mkdir()
            (tree / "index.html").write_text(key + " synthetic content", encoding="utf-8")
            (tree / release.GENERATED_VERSION_FILE).write_text("stale metadata", encoding="utf-8")

    def package(self, *, resume=False, commit="1" * 40):
        return release.package(self.output, self.sources, "1.41.0", commit, jobs=2, resume=resume)

    def test_reuse_is_exact_and_all_final_assets_are_checked(self):
        manifest = self.package()
        self.assertEqual([x["component"] for x in manifest["assets"]], ["backend", "admin", "h5"])
        with zipfile.ZipFile(self.output / "cangshuo-h5.zip") as zipped:
            self.assertEqual(zipped.namelist().count(release.GENERATED_VERSION_FILE), 1)
            meta = json.loads(zipped.read(release.GENERATED_VERSION_FILE))
            self.assertEqual(meta["buildId"], release.tree_sha256(self.sources["h5"]))
        with patch.object(release, "build_target", side_effect=AssertionError("unexpected recompression")):
            self.assertEqual(self.package(resume=True), manifest)
        with self.assertRaisesRegex(ValueError, "checkpoint does not match"):
            self.package(resume=True, commit="2" * 40)
        zipped = self.output / "cangshuo-admin.zip"
        orig = zipped.read_bytes()
        zipped.write_bytes(bytes([orig[0] ^ 1]) + orig[1:])  # same length, different digest
        with self.assertRaisesRegex(ValueError, "manifest or asset changed"):
            self.package(resume=True)

    def test_incomplete_run_keeps_verified_progress(self):
        real = release.build_target
        def fail_h5(component, *args):
            if component == "h5":
                raise OSError("simulated interruption")
            return real(component, *args)
        with patch.object(release, "build_target", side_effect=fail_h5):
            with self.assertRaisesRegex(OSError, "simulated"):
                self.package()
        self.assertFalse((self.output / release.MANIFEST).exists())
        state = release.read_json(self.output / release.STATE)
        self.assertCountEqual(state["assets"], ["backend", "admin"])
        with patch.object(release, "build_target", wraps=real) as build:
            receipt = self.package(resume=True)
            self.assertEqual([c.args[0] for c in build.call_args_list], ["h5"])
        self.assertEqual(receipt["createdAt"], state["createdAt"])
        self.assertEqual(receipt["assets"][0], state["assets"]["backend"])

    def test_invalid_build_version_never_generates_manifest(self):
        with zipfile.ZipFile(self.sources["backend"], "w") as jar:
            jar.writestr("BOOT-INF/classes/platform/catalog.json", '{"schemaVersion":1,"version":"1.40.0"}')
        with self.assertRaisesRegex(ValueError, "backend build version"):
            self.package()
        self.assertFalse((self.output / release.MANIFEST).exists())
