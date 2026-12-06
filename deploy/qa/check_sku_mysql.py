"""Local/CI SKU stock replay. Uses only a newly owned MySQL container, never an existing database."""
import argparse
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET

from check_fixture_suites import verified_count
from check_mysql84_schema import ROOT, IMAGE, checked, new_fixture, schema

SUITE = "com.delta.admin.ProductSkuMySqlIT"
CASES = {
    "canonicalStockAndOrderUseInnoDb", "adminCanSaveAndReadIndependentPriceAndStockButCustomerCannotWrite",
    "invalidSelectionsAndFlashConflictDoNotConsumeInventory", "lateFailureRollsBackOrderAndStock",
    "quantityAndNoticeAreRequiredAndCancelRestoresTheExactSkuHold", "dynamicBasePriceChangesOnlyForEffectiveOrdersAndLeavesFlashPriceFixed",
    "oneOfTwoIndependentBuyersGetsTheLastUnitAndCancelReleasesExactlyOnce",
    "deadlineRestoresOnlyUnpaidOrdersEvenWhenSkuIsNoLongerPublished", "timeoutAndUserCancelShareOneSkuAndCouponRelease",
    "adminCancellingAPlainOrderDoesNotReleaseAnotherHoldOrReassignedCoupon",
}


def verify_execution(reports, receipts):
    count = verified_count(reports, SUITE)
    root = ET.parse(reports / f"TEST-{SUITE}.xml").getroot()
    names = [case.get("name") for case in root.findall("testcase")]
    if count != len(CASES) or set(names) != CASES or set(receipts) != CASES or len(receipts) != count:
        raise ValueError("SKU suite cases or run-specific MySQL receipts do not match")
    return count


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--image", default=IMAGE)
    parser.add_argument("--settings", type=Path, default=ROOT / "delta-game/.mvn/ci-settings.xml")
    parser.add_argument("--maven-repo", type=Path, help="optional prepared offline Maven repository")
    args = parser.parse_args()
    mvn = shutil.which("mvn.cmd" if os.name == "nt" else "mvn")
    if not mvn:
        raise RuntimeError("Maven required")
    with new_fixture(args.image) as fixture:
        db = fixture.create_schema()
        fixture.sql(schema.render(), db, stage="canonical install")
        port = checked(fixture.docker + ["port", fixture.cid, "3306/tcp"])
        match = re.fullmatch(r"127\.0\.0\.1:([1-9][0-9]{0,4})", port)
        if not match or int(match[1]) > 65535:
            raise RuntimeError("expected a single owned loopback listener")
        secret = secrets.token_hex(32)
        fixture.sql("CREATE TABLE sku_qa_case(method VARCHAR(128) PRIMARY KEY) ENGINE=InnoDB", db)
        fixture.sql(f"CREATE USER 'delta_sku_qa'@'%' IDENTIFIED BY '{secret}'; "
                    f"GRANT SELECT,INSERT,UPDATE,DELETE ON `{db}`.* TO 'delta_sku_qa'@'%'")
        cmd = [mvn, "-o", "-B", "-ntp", "-s", str(args.settings.resolve())]
        if args.maven_repo:
            cmd += ["-Dmaven.repo.local=" + str(args.maven_repo.resolve())]
        cmd += ["-pl", "delta-admin", "-am", "-Dtest=ProductSkuMySqlIT", "-Dsurefire.failIfNoSpecifiedTests=false", "test"]
        env = dict(os.environ, DELTA_SKU_MYSQL="1", DELTA_SKU_MYSQL_PORT=match[1], DELTA_SKU_FIXTURE_ID=fixture.owner,
                   DELTA_SKU_MYSQL_PASSWORD=secret)
        # This disposable database runs in UTC. Use the same clock for JVM LocalDateTime
        # and MySQL NOW(), irrespective of the developer machine's default time zone.
        env["JAVA_TOOL_OPTIONS"] = (env.get("JAVA_TOOL_OPTIONS", "") + " -Duser.timezone=UTC").strip()
        run = subprocess.run(cmd, cwd=ROOT / "delta-game", env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                             text=True, encoding="utf-8", errors="replace", timeout=540)
        for line in run.stdout.splitlines():
            if re.match(r"^\[(?:INFO|ERROR)\] (?:Tests run:|BUILD (?:SUCCESS|FAILURE))", line):
                print(line.replace(secret, "[redacted]"))
        if run.returncode:
            # No SQL rows, credentials, request bodies or full error messages in CI output.
            kinds = sorted(set(re.findall(r"(?:[a-z][.\w]*\.)[A-Z]\w*(?:Exception|Error)\b", run.stdout)))
            raise RuntimeError(f"SKU Maven exit {run.returncode}; see local Surefire report; types={kinds[:12]}")
        receipts = fixture.sql("SELECT method FROM sku_qa_case ORDER BY method", db).splitlines()
        n = verify_execution(ROOT / "delta-game/delta-admin/target/surefire-reports", receipts)
        print(f"SKU: {n} named checks, {n} receipts in this fresh MySQL catalog, no H2 substitution.")


if __name__ == "__main__":
    main()
