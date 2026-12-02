"""Prove the real reward service against a new owned MySQL 8.4 and audit its final ledger.

Use an offline Maven installation with JAVA_HOME pointing at JDK 17. No host, URL,
existing database or credential can be supplied. Only SELECT counts leave the fixture.
"""
import argparse
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
import time

ROOT = next(p for p in Path(__file__).resolve().parents
            if (p / "deploy/qa/check_order_lifecycle_mysql.py").is_file())
sys.path.insert(0, str(ROOT / "deploy/qa"))
from check_ops_analytics_mysql import suite_receipts
from check_order_lifecycle_mysql import observer_fixture, audited
from check_mysql84_schema import checked, schema

SUITE = "RewardFundsMySqlIT"
GOALS = ["-Dtest=" + SUITE, "-Dsurefire.failIfNoSpecifiedTests=false", "test"]


def gate(output, run_suite, image="mysql:8.4.11"):
    output.parent.mkdir(parents=True, exist_ok=True)
    report = {"passed": False, "image": image}
    try:
        with observer_fixture(image, small=True) as f:
            db = f.create_schema()
            report["mysql"] = f.sql("SELECT VERSION()", db)
            if not report["mysql"].startswith("8.4."):
                raise RuntimeError("unexpected fixture engine")
            f.sql(schema.render(), db, stage="fresh canonical schema")
            # Inject a deterministic database error at the second posting, with no mocks or production DDL.
            f.sql("ALTER TABLE `transaction` ADD CONSTRAINT qa_reject_income CHECK "
                  "(type <> 'REWARD_INCOME' OR related_order_id <> 1360999)", db)
            port = re.fullmatch(r"127\.0\.0\.1:(\d+)", checked(f.docker + ["port", f.cid, "3306/tcp"]))
            if not port:
                raise RuntimeError("expected owned loopback binding")
            auth = secrets.token_hex(24)
            escaped = db.replace("_", "\\_")
            f.sql(f"CREATE USER 'ops_fixture'@'%' IDENTIFIED BY '{auth}'; "
                  f"GRANT SELECT,INSERT,UPDATE,DELETE ON `{escaped}`.* TO 'ops_fixture'@'%';")
            started = time.time()
            run_suite({"OPS_QA_PORT": port[1], "OPS_QA_SCHEMA": db, "OPS_QA_AUTH": auth})
            report["tests"] = suite_receipts(ROOT / "delta-game/delta-admin/target/surefire-reports",
                                              [SUITE], started)[SUITE]
            report["postings"] = dict(row.split("\t") for row in f.sql(
                "SELECT type,COUNT(*) FROM `transaction` WHERE type LIKE 'REWARD%' GROUP BY type", db).splitlines())
            if set(report["postings"]) != {"REWARD_PAY","REWARD_INCOME","REWARD_REFUND","REWARD_REVERSAL"}:
                raise RuntimeError("missing committed reward or reversal legs")
            report["rewards"] = dict(row.split("\t") for row in f.sql(
                "SELECT status,COUNT(*) FROM player_reward GROUP BY status", db).splitlines())
            if not {"PAID", "REVERSED"} <= report["rewards"].keys():
                raise RuntimeError("missing non-empty final reward populations")
            audit = audited(f, db)
            report.update(checks=audit["checks"], violations=audit["totalViolations"], auditedAt=audit["generatedAt"])
            if not audit["passed"]:
                raise RuntimeError("financial reconciliation failed")
        report["passed"] = True
    finally:
        output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf8")


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--maven", required=True, type=Path)
    p.add_argument("--settings", type=Path)
    p.add_argument("--repo", type=Path)
    p.add_argument("--image", default="mysql:8.4.11")
    p.add_argument("--output", required=True, type=Path)
    a = p.parse_args()
    args = [str(a.maven.resolve(strict=True)), "-o", "-B", "-ntp", "-pl", "delta-admin", "-am", "-DforkCount=0"]
    if a.settings:
        args += ["-s", str(a.settings.resolve(strict=True))]
    if a.repo:
        args += ["-Dmaven.repo.local=" + str(a.repo.resolve(strict=True))]
    gate(a.output, lambda env: subprocess.run(args + GOALS, cwd=ROOT/"delta-game",
                                               env=dict(os.environ, **env), check=True), a.image)
