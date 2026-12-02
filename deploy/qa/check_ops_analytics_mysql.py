"""Verify the additive observation migration and the report queries using an owned MySQL 8.4.

No production host, credentials or existing database can be supplied. Only the named synthetic
integration suites run; receipts are checked (including skipped cases) before reporting success.
"""
import argparse
import hashlib
import json
import os
import re
import secrets
import subprocess
import sys
import tempfile
from pathlib import Path
from xml.etree import ElementTree as ET

from check_order_lifecycle_mysql import observer_fixture, audited
from check_mysql84_schema import ROOT, checked, schema


def old_source(ref, directory):
    if not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", ref):
        raise ValueError("baseline must be a release tag")
    commit = checked(["git", "-C", str(ROOT), "rev-parse", "refs/tags/" + ref + "^{commit}"])
    subprocess.run(["git", "-C", str(ROOT), "merge-base", "--is-ancestor", commit, "HEAD"], check=True)
    base = "delta-game/delta-admin/src/"
    files = [*schema.archive_paths(ROOT), ROOT / schema.HISTORY, ROOT / schema.INVENTORY,
             ROOT / base / "main/java/com/delta/admin/config/MysqlSchemaValidator.java",
             ROOT / base / "test/java/com/delta/admin/config/MysqlSchemaFixture.java",
             ROOT / "deploy/migration/canonical_schema.py"]
    sqls = checked(["git", "-C", str(ROOT), "ls-tree", "-r", "--name-only", commit, "--", schema.DIR])
    files.extend(ROOT / f for f in sqls.splitlines() if f.endswith(".sql"))
    for path in set(files):
        rel = path.relative_to(ROOT)
        dest = directory / rel
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(subprocess.check_output(["git", "-C", str(ROOT), "show", commit + ":" + rel.as_posix()]))
    old_script = directory / "deploy/migration/canonical_schema.py"
    baseline = subprocess.check_output([sys.executable, "-B", str(old_script), "render"], text=True, encoding="utf8")
    return commit, baseline


def suite_receipts(path, suites, since):
    result = {}
    for suite in suites:
        hits = list(path.glob("TEST-*." + suite + ".xml"))
        if len(hits) != 1 or hits[0].stat().st_mtime < since - 2:
            raise RuntimeError("missing current XML receipt: " + suite)
        doc = ET.parse(hits[0]).getroot()
        tests = doc.findall("testcase")
        if (not tests or int(doc.get("tests", "0")) != len(tests) or any(
                int(doc.get(k, "-1")) != 0 for k in ("skipped", "errors", "failures")) or
                any(len(c.findall("skipped")+c.findall("error")+c.findall("failure")) for c in tests)):
            raise RuntimeError("failed or skipped integration test: " + suite)
        result[suite] = [c.get("name") for c in tests]
    return result


def run(args):
    import time
    if not args.connector.is_file() or not Path(os.environ["JAVA_HOME"]).is_dir():
        raise ValueError("provide a cached Connector/J and JAVA_HOME")
    if not args.migration_only and (not args.maven or not args.suites or not all(re.fullmatch(r"\w+MySqlIT", s) for s in args.suites)):
        raise ValueError("specify dedicated MySqlIT classes")
    temp_root = Path(tempfile.gettempdir())
    report = {"image": args.image, "passed": False}
    classes = ROOT / "delta-game/delta-admin/target/surefire-reports"
    args.output.parent.mkdir(parents=True, exist_ok=True)
    try:
        with tempfile.TemporaryDirectory(prefix="ops-analytics-", dir=temp_root) as tmp:
            temp = Path(tmp)
            commit, baseline = old_source(args.baseline, temp / "prior")
            report["baseline"] = commit
            bins = Path(os.environ["JAVA_HOME"]) / "bin"
            ext = ".exe" if os.name == "nt" else ""
            for label, root in (("old",temp/"prior"), ("new",ROOT)):
                dst = temp / label
                dst.mkdir()
                pre = root / "delta-game/delta-admin/src"
                checked([bins / ("javac"+ext), "-J-Xmx120m","--release","17","-encoding","UTF-8","-d",dst,
                         pre/"main/java/com/delta/admin/config/MysqlSchemaValidator.java",
                         pre/"test/java/com/delta/admin/config/MysqlSchemaFixture.java"])
            with observer_fixture(args.image, small=True) as f:
                db = f.create_schema()
                f.sql(baseline, db, stage="install actual previous release")
                # Non-zero, balanced synthetic sentinel, only inside the freshly owned loopback DB.
                f.sql("""INSERT INTO wallet(user_id,balance) VALUES (1350999001,7.50);
                         INSERT INTO `transaction`(user_type,user_id,type,amount,balance_before,balance_after)
                         VALUES ('USER',1350999001,'RECHARGE',7.50,0,7.50);""", db)
                sentinel = """SELECT w.balance,t.balance_before,t.amount,t.balance_after
                              FROM wallet w JOIN `transaction` t ON t.user_id=w.user_id
                              WHERE w.user_id=1350999001 AND t.user_type='USER' ORDER BY t.id"""
                original = f.sql(sentinel,db)
                if not original or not audited(f,db)["passed"]:
                    raise RuntimeError("invalid synthetic ledger before migration")
                step = schema.render(step_id="mysql/V015")
                report["deltaSqlSha256"] = hashlib.sha256(step.encode()).hexdigest()
                for turn in range(2):
                    f.sql(step, db, stage=f"upgrade pass {turn+1}")
                    receipt = f.sql("SELECT COUNT(*) FROM schema_migrations WHERE id='mysql/V015' AND source='CANONICAL'",db)
                    if receipt != "1":
                        raise RuntimeError("missing unique canonical receipt")
                report["migrationPasses"] = 2
                port = re.fullmatch(r"127\.0\.0\.1:(\d+)",checked(f.docker+["port",f.cid,"3306/tcp"]))
                if not port:
                    raise RuntimeError("expected owned loopback binding")
                port = port[1]
                auth = secrets.token_hex(24)
                escaped = db.replace("_", "\\_")
                for user, grant in (("schema_reader","SELECT"),("ops_fixture","SELECT,INSERT,UPDATE,DELETE")):
                    f.sql(f"CREATE USER '{user}'@'%' IDENTIFIED BY '{auth}'; GRANT {grant} ON \x60{escaped}\x60.* TO '{user}'@'%';")
                for label,root in (("old",temp/"prior"),("new",ROOT)):
                    env = dict(os.environ,P2A_FIXTURE_AUTH=auth)
                    checked([bins/("java"+ext),"-Xmx96m","-cp",str(temp/label)+os.pathsep+str(args.connector),
                             "com.delta.admin.config.MysqlSchemaFixture",port,db,str(root/schema.INVENTORY),
                             "compatible" if label=="old" else "exact"], env=env)
                    report[label+"ValidatorMismatches"] = 0
                pre = audited(f,db)
                if not pre["passed"]:
                    raise RuntimeError("baseline financial reconciliation failed")
                if args.migration_only:
                    report["scope"] = "migrationAndValidatorsOnly"
                    report["finance"] = {x["name"]:x["violations"] for x in pre["checks"]}
                    report["passed"] = True
                    return
                env = dict(os.environ,OPS_QA_PORT=port,OPS_QA_SCHEMA=db,OPS_QA_AUTH=auth)
                params = [str(args.maven),"-o","-B","-ntp","-pl","delta-admin","-am",
                          "-Dtest="+",".join(args.suites),"-Dsurefire.failIfNoSpecifiedTests=false","-DforkCount=0"]
                if args.settings:params += ["-s",str(args.settings)]
                if args.repo:params += ["-Dmaven.repo.local="+str(args.repo)]
                started=time.time()
                subprocess.run(params+["test"],cwd=ROOT/"delta-game",env=env,check=True)
                report["suites"] = suite_receipts(classes,args.suites,started)
                post = audited(f,db)
                report["syntheticLedgerUnchanged"] = f.sql(sentinel,db)==original
                if not report["syntheticLedgerUnchanged"]:
                    raise RuntimeError("synthetic ledger changed")
                report["finance"]={x["name"]:x["violations"] for x in post["checks"]}
                if not post["passed"] or len(report["finance"])!=12:raise RuntimeError("financial reconciliation failed")
        report["passed"] = True
    finally:
        args.output.write_text(json.dumps(report,ensure_ascii=False,indent=2)+"\n",encoding="utf8")


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--image", default="mysql:8.4.11")
    p.add_argument("--baseline", default="v1.34.0")
    p.add_argument("--connector",type=Path,required=True)
    p.add_argument("--suites", nargs="+")
    p.add_argument("--migration-only", action="store_true")
    p.add_argument("--output",type=Path,required=True)
    p.add_argument("--maven",type=Path)
    p.add_argument("--repo",type=Path)
    p.add_argument("--settings",type=Path)
    run(p.parse_args())
