"""Local disposable MySQL 8.4: rehearse one canonical additive migration with actual packaged JARs."""
from __future__ import annotations
import argparse
import hashlib
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "deploy/migration"))
from canonical_schema import plan, render
from check_mysql84_schema import new_fixture, checked, run
from financial_reconciliation import audit

OLD_JAR = "5b99076266cc89e2f8e811a45e0afda5d171a0ba0ff587490e6b6d75622c6710"
LAUNCHER = "org.springframework.boot.loader.launch.PropertiesLauncher"
VALIDATOR = "com.delta.admin.config.MysqlSchemaPreflight"

def sha(p):
    with p.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()

def compare_receipts(f, name, expected):
    rows = f.sql("SELECT id,checksum FROM schema_migrations WHERE source='CANONICAL' AND id LIKE 'mysql/%' ORDER BY id", name)
    assert [tuple(x.split('\t')) for x in rows.splitlines()] == [(s["id"], s["sha256"]) for s in expected]

def verify(old, new, image):
    assert sha(old) == OLD_JAR, "Old JAR differs from the independently verified 1.37.1 backend"
    for file, version in [(old, '1.37.1'), (new, '1.38.0')]:
        with zipfile.ZipFile(file) as z:
            import json
            assert json.loads(z.read("BOOT-INF/classes/platform/catalog.json"))["version"] == version
    assert old != new
    steps = plan()
    assert steps[-1]["id"] == "mysql/V016"
    canon = render()
    # Run the predecessor-only SQL on a new catalog via the selected canonical renderer's prefix.
    # V016 begins with an explicit marker after the V015 receipt (artifact bytes checked by the manifest).
    prior_clean = canon.partition("-- V016: tenant-local additive product rules and lucky wheel. No business row rewrites.")[0]
    assert prior_clean != canon
    prior = prior_clean + "\nDO RELEASE_LOCK(@delta_lock);\n"
    upgrade = render(step_id="mysql/V016")
    with new_fixture(image) as f:
        name = f.create_schema()
        f.sql(prior, name, stage="canonical 1.37.1 predecessor")
        compare_receipts(f, name, steps[:-1])
        # Host cannot use the MySQL container's private 127.0.0.1:3306; run package preflight
        # with a locally cached production Java image sharing only this fixture namespace.
        runtime = checked(f.docker + ["image", "inspect", "--format", "{{.Id}}", os.environ["QA_1380_JAVA_IMAGE"]])
        assert re.fullmatch("sha256:[a-f0-9]{64}", runtime)
        pw = secrets.token_hex(25)
        f.sql("CREATE USER 'validator'@'%' IDENTIFIED BY '" + pw + "'; "
              "GRANT SELECT ON \x60" + name.replace("_", r"\_") + "\x60.* TO 'validator'@'%';")
        def jar(file, expect_missing=False):
            f.prove()
            cmd = f.docker + ["run","--pull=never","--rm","-i","--user","0:0","--network","container:"+f.cid,
                              "--memory","256m","--entrypoint","java","--mount","type=bind,source="+str(file)+",target=/gate.jar,readonly",
                              runtime,"-XX:ActiveProcessorCount=1","-Xmx128m","-Dloader.main="+VALIDATOR,
                              "-cp","/gate.jar",LAUNCHER,name]
            output = run(cmd, data="validator\n"+pw+"\n", timeout=75)
            check = (output.stdout+"\n"+output.stderr).lower()
            if expect_missing:
                assert output.returncode and "schema mismatch" in check and "v016" in check, "Pre-migration new validator did not refuse"
            else:
                assert not output.returncode and "0 mismatches" in check, "Packaged read-only validator failed"
        jar(old)
        jar(new, True)
        f.sql("INSERT INTO category(id,name) VALUES(901,'isolated-category'); INSERT INTO product(category_id,name,price) VALUES(901,'registration-fixture',20.00)", name)
        f.sql("INSERT INTO order_sku_hold(order_id,sku_id) VALUES(901,901)", name)
        for n in (1,2):
            f.sql(upgrade, name, stage=f"execute V016 attempt {n}")
            compare_receipts(f,name,steps)
            assert f.sql("""SELECT pre_order_notice,min_order_quantity,max_order_quantity,virtual_sales,
                          CAST(show_sales AS UNSIGNED),CAST(price_hike_enabled AS UNSIGNED),CAST(lucky_wheel_enabled AS UNSIGNED)
                          FROM product WHERE name='registration-fixture'""",name) == "NULL\t1\t0\t0\t1\t0\t0"
            assert f.sql("SELECT quantity FROM order_sku_hold WHERE order_id=901", name) == "1"
        f.sql("UPDATE order_sku_hold SET quantity=3 WHERE order_id=901", name)
        f.sql(upgrade, name, stage="V016 replay preserves multi-unit holds")
        assert f.sql("SELECT quantity FROM order_sku_hold WHERE order_id=901", name) == "3"
        jar(old)
        jar(new)
        result = audit(f.cid, name, runner=lambda _, sql: f.sql(sql, name))
        assert result["passed"] and len(result["checks"])==12 and result["totalViolations"]==0
        print("PASS MySQL 8.4: V016 replay; old/new packaged SELECT-only validators (0 mismatches); 12/12 finance zero violations")

if __name__ == "__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    for arg in ("old-jar","new-jar"):cli.add_argument("--"+arg,required=True,type=Path)
    cli.add_argument("--image",default="mysql:8.4.11")
    args=cli.parse_args()
    verify(args.old_jar.resolve(strict=True),args.new_jar.resolve(strict=True),args.image)
