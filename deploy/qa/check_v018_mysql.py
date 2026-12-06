#!/usr/bin/env python3
"""V018 upgrade, query plans and rollback preflight on owned MySQL containers only."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
from pathlib import Path
import re
import secrets
import sys
import zipfile

from check_v017_mysql import IMAGES, LAUNCHER, RECEIPTS, VALIDATOR, fixture, image_id
from check_mysql84_schema import assert_equal, docker_cli, run
from financial_reconciliation import audit
import canonical_schema as schema

EXPECTED = {
    "hall": ("idx_order_hall_created", "SELECT id,amount FROM `order` WHERE status='PAID' "
             "AND deleted=0 AND player_id IS NULL ORDER BY created_at DESC LIMIT 20"),
    "chat": ("idx_chat_session_peer_recent", "SELECT id FROM chat_session WHERE id1=77 AND status='ACTIVE' "
             "ORDER BY last_message_at DESC,id DESC LIMIT 20"),
    "media": ("idx_media_asset_created", "SELECT id,path,name FROM media_asset "
              "WHERE created_at>='2002-01-01' ORDER BY created_at DESC,id DESC LIMIT 20"),
}
TABLES = ("`order`", "chat_session", "media_asset", "wallet", "`transaction`")


def seed(f, db):
    f.sql("""SET SESSION cte_max_recursion_depth=10001;
    CREATE TEMPORARY TABLE n (i INT PRIMARY KEY);
    INSERT INTO n WITH RECURSIVE seq AS
        (SELECT 1 i UNION ALL SELECT i+1 FROM seq WHERE i<10000) SELECT i FROM seq;
    INSERT INTO `order` (order_no,user_id,product_id,product_name,amount,game_account,status,deleted,player_id,created_at)
        SELECT CONCAT('fixture-',i),1,1,'fixture',5,'',IF(MOD(i,4)=0,'COMPLETED','PAID'),
        IF(MOD(i,5)=0,1,0),IF(MOD(i,17)=0,NULL,1),TIMESTAMP('2002-01-01')+INTERVAL i SECOND FROM n;
    INSERT INTO chat_session (id1,id2,status,last_message_at)
        SELECT IF(MOD(i,25)=0,77,i+1000),i+20000,IF(MOD(i,6)=0,'CLOSED','ACTIVE'),
        TIMESTAMP('2002-01-01')+INTERVAL i SECOND FROM n;
    INSERT INTO media_asset (path,name,size_bytes,width,height,mime,created_at)
        SELECT CONCAT('/file/sample-',i,'.png'),'test',i,3,2,'image/png',
        TIMESTAMP('2002-01-01')+INTERVAL i SECOND FROM n;
    INSERT INTO wallet(user_id,balance,frozen_amount) VALUES (1,0,0);
    ANALYZE TABLE `order`,chat_session,media_asset;
    """, db, stage="synthetic benchmark rows")


def query_plans(f, db):
    plans = {}
    for name, (_, sql) in EXPECTED.items():
        row = f.sql("EXPLAIN " + sql, db).split("\t")
        if len(row) != 12:
            raise AssertionError("unexpected one-table MySQL EXPLAIN layout")
        plans[name] = {"key": row[6], "estimate": row[9], "filesort": "filesort" in row[11]}
    return plans


def lock_probe(f, db):
    # Both sessions increment the same wallet under its row lock; never use actual tenant credentials.
    f.prove()
    argv = f.docker + ["exec", "-i", f.cid, "mysql", "--no-defaults", "--protocol=SOCKET", "-uroot", "-BN", db]
    def deposit():
        result = run(argv, data="""START TRANSACTION;
            SELECT balance INTO @before FROM wallet WHERE user_id=1 FOR UPDATE;
            DO SLEEP(0.2);
            UPDATE wallet SET balance=@before+1 WHERE user_id=1;
            INSERT INTO `transaction` (user_id,user_type,type,amount,balance_before,balance_after)
                VALUES (1,'USER','RECHARGE',1,@before,@before+1);
            COMMIT;""")
        if result.returncode:
            raise AssertionError("synthetic wallet transaction failed")
    with ThreadPoolExecutor(max_workers=2) as pool:
        list(pool.map(lambda _: deposit(), range(2)))
    assert_equal(f.sql("SELECT CAST(balance AS SIGNED) FROM wallet WHERE user_id=1", db), "2")
    assert_equal(f.sql("SELECT COUNT(*) FROM `transaction`", db), "2")


def check_package(path, digest, inventory):
    with path.open("rb") as file:
        assert_equal(hashlib.file_digest(file, "sha256").hexdigest(), digest)
    with zipfile.ZipFile(path) as jar:
        assert_equal(jar.read("BOOT-INF/classes/db/mysql-schema.tsv").decode("utf-8").splitlines(),
                     inventory.splitlines())


def packaged_checks(f, db, image, old, new):
    secret = secrets.token_hex(24)
    identifier = db.replace("_", r"\_")
    f.sql(f"CREATE USER 'validator'@'%' IDENTIFIED BY '{secret}'; "
          f"GRANT SELECT ON `{identifier}`.* TO 'validator'@'%'")
    def check(path, required=None):
        f.prove()
        args = f.docker + ["run", "--pull=never", "--rm", "-i", "--network", "container:"+f.cid,
                          "--cpus=1", "--memory=256m", "--pids-limit=64", "--user=0:0",
                          "--entrypoint", "java", "--mount", f"type=bind,source={path},target=/gate.jar,readonly",
                          image, "-XX:ActiveProcessorCount=1", "-Xmx128m", "-Dloader.main="+VALIDATOR,
                          "-cp", "/gate.jar", LAUNCHER, db]
        outcome = run(args, data=f"validator\n{secret}\n", timeout=75)
        if required:
            if not outcome.returncode or not all(word in outcome.stderr for word in ("schema mismatch", required)):
                raise AssertionError("candidate did not refuse invalid V018 metadata")
        elif outcome.returncode or "0 mismatches" not in outcome.stdout:
            raise AssertionError(f"packaged preflight failed: exit {outcome.returncode}")
    def gate(*, migrated):
        check(old)
        check(new, required=None if migrated else "V018")
    return gate


def verify(docker, image, jars=None):
    full = schema.render()
    marker = "CREATE TEMPORARY TABLE IF NOT EXISTS delta_guard_v018_media_path_collation"
    prefix, separator, _ = full.partition(marker)
    if not separator:
        raise ValueError("V017 prefix not found")
    v018 = schema.render(step_id="mysql/V018")
    full_receipts = [step for step in schema.plan() if step["id"] <= "mysql/V018"]
    with fixture(docker, image) as f:
        db = f.create_schema()
        v017_raw = (schema.ROOT / full_receipts[-2]["file"]).read_text("utf-8")
        f.sql(prefix.split(v017_raw, 1)[0] + "DO RELEASE_LOCK(@delta_lock);\n", db, stage="V001–V016")
        f.sql(v018, db, reject="delta_guard_complete_predecessors", stage="missing predecessor")
        f.sql(schema.render(step_id="mysql/V017"), db, stage="V017")
        seed(f, db)
        gate = packaged_checks(f, db, *jars) if jars else None
        if gate:
            gate(migrated=False)
        before = f.sql(RECEIPTS, db)
        checksums = f.sql("CHECKSUM TABLE " + ",".join(TABLES) + " EXTENDED", db)
        plans = query_plans(f, db)
        f.sql("ALTER TABLE media_asset ADD INDEX idx_media_asset_created(width)", db)
        f.sql(v018, db, reject="delta_guard_idx_media_asset_created", stage="refuse mismatched same-name index")
        assert_equal(f.sql(RECEIPTS, db), before)
        f.sql("ALTER TABLE media_asset DROP INDEX idx_media_asset_created", db)  # owned synthetic test index
        f.sql(v018, db, stage="apply V018")
        f.sql("ANALYZE TABLE `order`,chat_session,media_asset", db)
        migrated = f.sql(RECEIPTS, db)
        assert_equal(migrated.rsplit("\n", 1)[0], before)
        assert_equal(len(migrated.splitlines()), len(full_receipts))
        f.sql(v018, db, stage="replay V018")
        assert_equal(f.sql(RECEIPTS, db), migrated)
        assert_equal(f.sql("CHECKSUM TABLE " + ",".join(TABLES) + " EXTENDED", db), checksums)
        after = query_plans(f, db)
        for name, (key, _) in EXPECTED.items():
            assert_equal((after[name]["key"], after[name]["filesort"]), (key, False))
            print(f"{image} EXPLAIN {name}: {plans[name]} -> {after[name]}", flush=True)
        if gate:
            gate(migrated=True)
        lock_probe(f, db)
        result = audit(f.cid, db, runner=lambda _, sql: f.sql(sql, db))
        assert_equal((result["passed"], len(result["checks"]), result["totalViolations"]), (True, 12, 0))
        print(f"PASS {image}: upgrade/replay, unchanged table checksums, serialized wallet fixture, "
              f"finance 12/12 zero violations; {'both JARs 0 mismatch' if gate else 'JARs not tested'}", flush=True)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--sql-only", action="store_true")
    for age in ("old", "new"):
        p.add_argument("--"+age+"-jar", type=Path)
        p.add_argument("--"+age+"-sha256")
    p.add_argument("--java-image")
    a = p.parse_args()
    schema.check()
    docker = docker_cli()
    jars = None
    if not a.sql_only:
        if not (a.java_image and a.old_jar and a.new_jar and
                all(re.fullmatch(r"[a-f0-9]{64}", s or "") for s in (a.old_sha256, a.new_sha256))):
            p.error("provide SHA-pinned packages and a cached Java image, or explicitly use --sql-only")
        new = "".join(line for line in schema.contract().splitlines(keepends=True)
                      if not any(step["file"] in line for step in schema.plan() if step["id"] > "mysql/V018"))
        old = "".join(line for line in new.splitlines(keepends=True) if "V018__" not in line)
        check_package(a.old_jar, a.old_sha256, old)
        check_package(a.new_jar, a.new_sha256, new)
        jars = image_id(docker, a.java_image), a.old_jar.resolve(), a.new_jar.resolve()
    for image in IMAGES:
        verify(docker, image, jars)


if __name__ == "__main__":
    main()
