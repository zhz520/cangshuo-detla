import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from shared_retention import backup_fingerprints, cleanup


class RetentionTests(unittest.TestCase):
    def setUp(self):
        area = TemporaryDirectory()
        self.addCleanup(area.cleanup)
        root = Path(area.name).resolve()
        self.state, self.root = root / "state", root / "shared"
        self.ids = ["10000000-0000-0000-0000-%012d" % i for i in range(1, 4)]
        for h in ("backups", "retention", "inbox", "processing"):
            (self.state / h).mkdir(parents=True)
        for key in self.ids:
            b = self.state / "backups" / key
            b.mkdir()
            for f in ("tenant-jax.sql", "customer-files.tar.gz"):
                (b / f).write_text("not empty", encoding="utf-8")
            d = self.root / "releases" / key
            for n in ("backend/delta-admin.jar", "admin/index.html", "h5/index.html"):
                f = d / n
                f.parent.mkdir(parents=True)
                f.write_text("artifact", encoding="utf-8")
        old, prior, live = self.ids
        try:
            (self.root / "current").symlink_to(self.root / "releases" / live, target_is_directory=True)
        except OSError as e:
            self.skipTest("directory symlinks unavailable: " + type(e).__name__)
        self.write(self.state / "current.json", {"releaseId": live, "release": "1.39.0"})
        self.write(self.state / "retention" / (live + ".json"),
                   {"current": live, "previousRelease": prior, "previousPath": str(self.root / "releases" / prior),
                    "backup": backup_fingerprints(self.state / "backups" / live, ["jax"])})
        (self.state / "audit.jsonl").write_text("".join(json.dumps(dict(
            releaseId=key, at=f"2026-12-0{i}T00:00:00Z", result="SUCCEEDED", serviceGroupId="test", tenants=["jax"]
        )) + "\n" for i, key in enumerate(self.ids, 1)), encoding="utf-8")
        self.cfg = dict(service_group_id="test", allow_execute=True, root=str(self.root), state_dir=str(self.state))

    def write(self, path, doc):
        path.write_text(json.dumps(doc), encoding="utf-8")

    def test_keeps_only_current_backup_and_matching_previous_release(self):
        old, prior, live = self.ids
        unknown = self.state / "backups" / "unclassified"
        unknown.mkdir()
        (self.root / "releases" / live / "admin.zip").write_bytes(b"owned download")
        report = cleanup(self.cfg, live, "test", sources=lambda: {self.root / "releases" / live})
        self.assertEqual(report["removed"], {"releases": 1, "backups": 2, "downloads": 1})
        self.assertTrue(unknown.is_dir())
        self.assertEqual({p.name for p in (self.state / "backups").iterdir()}, {live, unknown.name})
        self.assertEqual({p.name for p in (self.root / "releases").iterdir()}, {live, prior})

    def test_mount_or_recovery_blocks_before_any_deletion(self):
        old, prior, live = self.ids
        with self.assertRaisesRegex(ValueError, "referenced"):
            cleanup(self.cfg, live, "test", sources=lambda: {self.root / "releases" / old / "backend"})
        (self.state / "journal.json").touch()
        with self.assertRaisesRegex(ValueError, "recovery"):
            cleanup(self.cfg, live, "test", sources=set)
        self.assertTrue(all((self.state / "backups" / key).is_dir() for key in self.ids))

    def test_changed_rollback_snapshot_blocks_even_if_same_length(self):
        old, prior, live = self.ids
        (self.state / "backups" / live / "tenant-jax.sql").write_text("tampered!", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "sealed receipt"):
            cleanup(self.cfg, live, "test", sources=set)
        self.assertTrue(all((self.state / "backups" / key).is_dir() for key in self.ids))
