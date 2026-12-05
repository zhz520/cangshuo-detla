import hashlib
import json
import os
import time
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import shared_retention as engine


def sha(data):
    return hashlib.sha256(data).hexdigest()


class RetentionTests(unittest.TestCase):
    def setUp(self):
        area = TemporaryDirectory()
        self.addCleanup(area.cleanup)
        base = Path(area.name).resolve()
        self.state, self.root = base / "state", base / "root"
        self.rows = []
        for name in ("backups", "inbox", "processing", "retention"):
            (self.state / name).mkdir(parents=True)
        versions = ["1.46.0", "1.45.1", "1.45.0", "1.44.0"]
        audit = []
        for i, v in enumerate(versions):
            key = "10000000-0000-0000-0000-%012d" % i
            d = self.root / "releases" / key
            b = self.state / "backups" / key
            b.mkdir()
            for n in ("tenant-jax.sql", "customer-files.tar.gz"):
                (b / n).write_bytes((v+n).encode())
            builds, archives = {}, {}
            for k in engine.PARTS:
                (d / k).mkdir(parents=True)
                if k == "backend":
                    data = v.encode()
                    (d / k / "delta-admin.jar").write_bytes(data)
                    builds[k] = sha(data)
                else:
                    h = hashlib.sha256()
                    for n in ("assets/main.js", "index.html"):
                        data = (k+v+n).encode()
                        f = d / k / n
                        f.parent.mkdir(exist_ok=True)
                        f.write_bytes(data)
                        h.update(len(n).to_bytes(8, "big") + n.encode() + len(data).to_bytes(8, "big") + data)
                    builds[k] = h.hexdigest()
                    self.write(d / k / "cangshuo-version.json", dict(version=v, component=k, buildId=builds[k]))
                data = (k+v).encode()
                (d / (k+".zip")).write_bytes(data)
                archives[k] = sha(data)
            self.rows.append(dict(id=key, version=v, builds=builds, archives=archives))
            audit.append(dict(releaseId=key, result="SUCCEEDED", serviceGroupId="test", tenants=["jax"],
                              targetVersion=v, fromVersion=(versions+["1.43.0"])[i+1]))
        self.audit = self.state / "audit.jsonl"
        self.audit.write_text("".join(json.dumps(r)+"\n" for r in audit), encoding="utf-8")
        for a, b in zip(self.rows, self.rows[1:]):
            self.write(self.state / "retention" / (a["id"]+".json"), {
                "current": a["id"], "previousPath": str(self.root / "releases" / b["id"]),
                "previousRelease": b["id"], "backup": engine.backup_fingerprints(self.state / "backups" / a["id"], ["jax"])})
        self.live = self.rows[0]["id"]
        try:
            (self.root / "current").symlink_to(self.root / "releases" / self.live, target_is_directory=True)
        except OSError as e:
            self.skipTest("directory symlinks unavailable: " + str(e))
        self.write(self.state / "current.json", dict(releaseId=self.live, release=versions[0],
                   components=dict.fromkeys(engine.PARTS, versions[0])))
        self.cfg = dict(service_group_id="test", allow_execute=True, root=str(self.root), state_dir=str(self.state))
        self.scope = dict(group="test", tenants=["jax"], lineage=self.rows, expires=int(time.time())+3600)

    def write(self, path, obj):
        path.write_text(json.dumps(obj), encoding="utf-8")

    def call(self, expected=None, sources=set):
        return engine.cleanup(self.cfg, self.live, "test", scope=self.scope, expected=expected, sources=sources)

    def folder(self, i, kind):
        return (self.root if kind == "releases" else self.state) / kind / self.rows[i]["id"]

    def test_review_exact_apply_protects_both_entire_trees_and_correct_snapshot(self):
        unknown = self.root / "releases" / "unregistered"
        unknown.mkdir()
        legal = self.state / "legal-audit"
        legal.write_bytes(b"protected")
        # The oldest pre-upgrade snapshot is OUTSIDE the scope even though its directory ID is on the list.
        self.assertTrue(self.folder(3, "backups").is_dir())
        kept = {p: p.read_bytes() for d in [self.folder(0,"releases"),self.folder(1,"releases"),
                self.folder(0,"backups"),self.folder(3,"backups"), self.state / "retention"]
                for p in d.rglob("*") if p.is_file()}
        kept.update({legal: legal.read_bytes(), self.audit: self.audit.read_bytes()})
        self.assertEqual(sum(p.suffix == ".zip" for p in kept), 6)
        preview = self.call()
        self.assertEqual(preview, self.call())
        candidates = preview["plan"]["candidates"]
        self.assertEqual({(r["kind"],r["version"]) for r in candidates},
                         {(k,v) for k in ("backups","releases") for v in ("1.44.0","1.45.0")})
        self.assertEqual({Path(r["path"]) for r in candidates},
                         {self.folder(i,"backups") for i in (1,2)} | {self.folder(i,"releases") for i in (2,3)})
        self.assertTrue(all((Path(r["path"]) / n).is_file() for r in candidates for n in r["files"]))
        result = self.call(preview["planSha256"])
        self.assertEqual(result["native"]["removed"], dict(downloads=0, releases=2, backups=2))
        self.assertTrue(unknown.is_dir())
        self.assertTrue(all(p.read_bytes()==b for p,b in kept.items()))
        self.assertEqual(self.call()["plan"]["candidates"], [])
        with self.assertRaisesRegex(ValueError, "preview differs"):
            self.call(preview["planSha256"])

    def test_unknown_nested_file_directory_or_unexpected_snapshot_no_deletion(self):
        preview = self.call()
        for target in (self.folder(2,"releases")/"admin/assets/legal.audit",
                       self.folder(2,"releases")/"manifest.json", self.folder(1,"backups")/"tenant-other.sql"):
            target.write_bytes(b"hold")
            with self.assertRaises(ValueError):
                self.call(preview["planSha256"])
            self.assertTrue(self.folder(1,"backups").is_dir())
            self.assertEqual(target.read_bytes(), b"hold")
            target.unlink()
        (self.folder(2,"releases")/"admin/assets/empty").mkdir()
        with self.assertRaisesRegex(ValueError,"empty"):
            self.call()

    def test_stale_preview_on_same_bytes_new_inode_or_scope_binding(self):
        preview = self.call()
        self.scope["ticketSha256"] = "a"*64
        with self.assertRaisesRegex(ValueError, "preview differs"):
            self.call(preview["planSha256"])
        del self.scope["ticketSha256"]
        p = self.folder(1,"backups") / "tenant-jax.sql"
        r = p.with_suffix(".replacement")
        r.write_bytes(p.read_bytes())
        r.replace(p)
        with self.assertRaisesRegex(ValueError, "preview differs"):
            self.call(preview["planSha256"])
        self.assertTrue(self.folder(3,"releases").is_dir())

    def test_snapshot_lineage_and_tamper_refused(self):
        f = self.folder(1,"backups") / "tenant-jax.sql"
        data = f.read_bytes()
        f.write_bytes(b"x"*len(data))
        with self.assertRaisesRegex(ValueError, "sealed receipt"):
            self.call()
        f.write_bytes(data)
        p = self.state / "retention" / (self.rows[2]["id"]+".json")
        row = json.loads(p.read_text())
        row["previousRelease"] = self.live
        self.write(p,row)
        with self.assertRaisesRegex(ValueError,"lineage"):
            self.call()

    def test_wrong_tree_zip_missing_protected_zip_or_symlink(self):
        p = self.folder(3,"releases")/"h5.zip"
        p.unlink()  # Historical archives may already be absent; extracted build remains provable.
        self.call()
        p.symlink_to(self.folder(0,"releases")/"h5.zip")
        with self.assertRaisesRegex(ValueError, "alias"):
            self.call()
        p.unlink()
        p = self.folder(1,"releases")/"backend.zip"
        p.write_bytes(b"different")
        with self.assertRaisesRegex(ValueError,"ZIP"):
            self.call()
        p.unlink()
        with self.assertRaises(FileNotFoundError):
            self.call()

    def test_queue_lock_mount_and_failed_audit_all_stop_before_delete(self):
        p = self.call()["planSha256"]
        for n in ("execute.lock","journal.json","maintenance","processing/claimed","inbox/queued"):
            path = self.state / n
            path.touch()
            with self.assertRaises((ValueError,FileExistsError)):
                self.call(p)
            self.assertTrue(path.exists())
            path.unlink()
        for m in (self.folder(2,"releases"), self.folder(2,"releases")/"backend", self.root):
            with self.assertRaisesRegex(ValueError,"referenced"):
                self.call(p,lambda:{m})
        refs=iter([set(),{self.folder(2,"releases")}])
        with self.assertRaisesRegex(ValueError,"now referenced"):
            self.call(p, lambda:next(refs))
        with self.audit.open("a") as f:
            f.write(json.dumps(dict(releaseId=self.rows[3]["id"],result="ROLLED_BACK"))+"\n")
        with self.assertRaisesRegex(ValueError,"audit"):
            self.call(p)
        self.assertTrue(all(self.folder(i,"backups").is_dir() for i in range(4)))

    def test_expiry_failed_group_and_unproven_receipt_do_not_remove(self):
        self.cfg["allow_execute"] = False
        with self.assertRaisesRegex(ValueError, "enabled service group"):
            self.call()
        self.cfg["allow_execute"] = True
        self.scope["expires"] = time.time() - 1
        with self.assertRaisesRegex(ValueError, "expired"):
            self.call()
        self.scope["expires"] = time.time() + 3600
        self.rows[1]["nativeReceiptSha256"] = "0"*64
        with self.assertRaisesRegex(ValueError, "historical receipt drift"):
            self.call()
        del self.rows[1]["nativeReceiptSha256"]
        self.rows[2]["snapshotSeal"] = "0"*64
        with self.assertRaisesRegex(ValueError, "historical snapshot seal drift"):
            self.call()
        self.assertTrue(all(self.folder(i,"backups").is_dir() for i in range(4)))

    def test_pointer_drift_at_host_interlock_aborts_all(self):
        def changed(plan, sha):
            self.assertTrue((self.state / "execute.lock").is_file())
            self.write(self.state / "current.json", {"releaseId": self.rows[2]["id"]})
        with self.assertRaisesRegex(ValueError, "identity changed"):
            engine.cleanup(self.cfg, self.live, "test", scope=self.scope, expected=self.call()["planSha256"],
                           sources=set, before_apply=changed)
        self.assertTrue(all(self.folder(i,"releases").is_dir() for i in range(4)))

    @unittest.skipUnless(os.name == "posix","Linux Docker host paths")
    def test_only_exact_running_worker_management_binds_exempt(self):
        cid, other = "a"*64,"b"*64
        self.scope.update(containerId=cid,imageId="sha256:"+"c"*64)
        mount = dict(Source="/www/delta", Destination="/www/delta", Type="bind")
        def check(rows):
            with patch("shared_retention.subprocess.check_output", side_effect=[
                    cid+"\n"+other+"\n","\n".join(rows)]):
                return engine.mounted_sources(self.scope)
        worker = cid+" /delta-shared-worker "+self.scope["imageId"]+" running "
        peer = other+" /peer image exited "
        self.assertEqual(check([worker+json.dumps([mount]),peer+"[]"]),set())
        self.assertIn(Path("/www/delta"),check([worker+json.dumps([mount]), peer+json.dumps([mount])]))
        with self.assertRaisesRegex(ValueError,"identity"):
            check([worker.replace("running","exited")+"[]",peer+"[]"])
