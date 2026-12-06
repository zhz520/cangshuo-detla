"""Rehearse V017 on disposable local MySQL 8.4 and production-matching 8.0.46.

Uses only cached Docker images; no customer DB, published ports, volumes or Maven.
Pass both real packaged JARs and independently recorded digests for the release gate.
"""
from __future__ import annotations

import argparse
from contextlib import contextmanager
import hashlib
import json
from pathlib import Path
import re
import secrets
import sys
import time
import uuid
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "deploy/migration"))
import canonical_schema as schema
from check_mysql84_schema import Fixture, LABEL, assert_equal, checked, docker_cli, run
from financial_reconciliation import audit

IMAGES = ("mysql:8.4.11", "mysql:8.0.46")
STEP = "mysql/V017"
RECEIPTS = ("SELECT id,checksum,source,applied_at FROM schema_migrations "
            "WHERE id LIKE 'mysql/%' ORDER BY id")
LAUNCHER = "org.springframework.boot.loader.launch.PropertiesLauncher"
VALIDATOR = "com.delta.admin.config.MysqlSchemaPreflight"


def image_id(docker, image):
    ident = checked(docker + ["image", "inspect", "--format", "{{.Id}}", image])
    if not re.fullmatch(r"sha256:[0-9a-f]{64}", ident):
        raise RuntimeError("unproven local image identity")
    return ident


@contextmanager
def fixture(docker, image):
    if not re.fullmatch(r"mysql:(?:8\.4\.(?:0|[1-9][0-9]*)|8\.0\.46)", image):
        raise ValueError("use mysql:8.4.<patch> or mysql:8.0.46")
    ident = image_id(docker, image)
    owner = uuid.uuid4().hex
    cid = checked(docker + ["create", "--pull=never", "--network=none", "--label", f"{LABEL}={owner}",
                            "--cpus=1", "--memory=768m", "--memory-swap=768m", "--pids-limit=128",
                            "--tmpfs", "/var/lib/mysql:rw,nosuid,nodev,size=384m",
                            "--tmpfs", "/tmp:rw,nosuid,nodev,size=32m",
                            "-e", "MYSQL_ALLOW_EMPTY_PASSWORD=yes", "-e", "MYSQL_ROOT_HOST=localhost",
                            ident, "mysqld", "--innodb-buffer-pool-size=64M",
                            "--innodb-redo-log-capacity=32M", "--max-connections=12",
                            "--bind-address=127.0.0.1", "--performance-schema=OFF", "--mysqlx=OFF",
                            "--skip-log-bin"])
    f = Fixture(docker, cid, owner)
    try:
        f.prove()
        checked(docker + ["start", cid])
        for _ in range(90):
            if run(docker + ["exec", cid, "mysqladmin", "--no-defaults", "--protocol=TCP",
                             "-h127.0.0.1", "ping"]).returncode == 0:
                break
            time.sleep(1)
        else:
            raise RuntimeError("fixture MySQL not ready")
        version = f.sql("SELECT VERSION()")
        assert_equal(version.split("-")[0], image.split(":")[1])
        print(f"owned MySQL {version}: {ident} container={cid}", flush=True)
        yield f
    finally:
        f.prove()
        checked(docker + ["rm", "-f", "-v", cid])
        print(f"removed owned container: {cid}", flush=True)


def validate_package(file, digest, version, inventory):
    with file.open("rb") as handle:
        if hashlib.file_digest(handle, "sha256").hexdigest() != digest:
            raise ValueError(f"{version}: packaged JAR SHA-256 mismatch")
    with zipfile.ZipFile(file) as jar:
        if json.loads(jar.read("BOOT-INF/classes/platform/catalog.json"))["version"] != version:
            raise ValueError(f"{version}: packaged catalog version mismatch")
        packaged = jar.read("BOOT-INF/classes/db/mysql-schema.tsv").decode("utf-8").splitlines()
        if packaged != inventory.splitlines():
            raise ValueError(f"{version}: packaged schema inventory mismatch")


def preflight(f, db, runtime, jars):
    password = secrets.token_hex(24)
    escaped = db.replace("_", r"\_")
    f.sql(f"CREATE USER 'validator'@'%' IDENTIFIED BY '{password}'; "
          f"GRANT SELECT ON `{escaped}`.* TO 'validator'@'%';")

    def check(file, *, missing=False):
        f.prove()
        argv = f.docker + ["run", "--pull=never", "--rm", "-i", "--network", "container:" + f.cid,
                           "--cpus=1", "--memory=256m", "--pids-limit=64", "--user=0:0",
                           "--entrypoint", "java", "--mount", f"type=bind,source={file},target=/gate.jar,readonly",
                           runtime, "-XX:ActiveProcessorCount=1", "-Xmx128m", "-Dloader.main=" + VALIDATOR,
                           "-cp", "/gate.jar", LAUNCHER, db]
        result = run(argv, data=f"validator\n{password}\n", timeout=75)
        if missing:
            output = (result.stdout + result.stderr).lower()
            if not result.returncode or not all(s in output for s in ("schema mismatch", "media_asset", "v017")):
                raise RuntimeError("new packaged validator did not reject the missing V017 schema")
        elif result.returncode or "0 mismatches" not in result.stdout:
            raise RuntimeError(f"packaged SELECT-only validator failed (exit {result.returncode})")

    def check_packages(*, migrated):
        check(jars[0])
        if len(jars) == 2:
            check(jars[1], missing=not migrated)

    return check_packages


def verify(docker, image, steps, predecessor, runtime=None, jars=None):
    v016 = schema.render(step_id="mysql/V016")
    v017 = schema.render(step_id=STEP)
    with fixture(docker, image) as f:
        db = f.create_schema()
        f.sql(predecessor, db, stage="canonical V001–V015")
        f.sql(v017, db, reject="delta_guard_complete_predecessors", stage="reject missing V016")
        presence = ("SELECT COUNT(*) FROM information_schema.tables "
                    "WHERE table_schema=DATABASE() AND table_name='media_asset'")
        assert_equal(f.sql(presence, db), "0")
        f.sql(v016, db, stage="canonical V016 predecessor")
        f.sql("INSERT INTO category(id,name) VALUES (901,'fixture-original'); "
              "UPDATE schema_migrations SET applied_at='2002-01-01' WHERE source='CANONICAL'", db)
        previous = f.sql(RECEIPTS, db)
        ids = lambda records: [tuple(row.split("\t")[:3]) for row in records.splitlines()]
        expected = [(s["id"], s["sha256"], "CANONICAL") for s in steps]
        assert_equal(ids(previous), expected[:-1])
        check = preflight(f, db, runtime, jars) if jars else None
        if check:
            check(migrated=False)
        # A pre-existing wrong collation must never be silently receipted or converted.
        ddl = (ROOT / steps[-1]["file"]).read_text("utf-8")
        f.sql(ddl.replace("COLLATE utf8mb4_0900_bin", "COLLATE utf8mb4_general_ci"), db)
        f.sql(v017, db, reject="delta_guard_media_asset_path_collation", stage="refuse wrong path collation")
        assert_equal(f.sql(RECEIPTS, db), previous)
        assert_equal(f.sql("SELECT COLLATION_NAME FROM information_schema.columns WHERE table_schema=DATABASE() "
                           "AND table_name='media_asset' AND column_name='path'", db), "utf8mb4_general_ci")
        # Discard only the deliberately malformed, empty table in this owned fixture.
        f.sql("DROP TABLE media_asset", db)
        f.sql(v017, db, stage="upgrade V016 → V017")
        assert_equal(f.sql(presence, db), "1")
        assert_equal(f.sql("SELECT COLLATION_NAME FROM information_schema.columns WHERE table_schema=DATABASE() "
                           "AND table_name='media_asset' AND column_name='path'", db), "utf8mb4_0900_bin")
        receipt = f.sql(RECEIPTS, db)
        assert_equal(ids(receipt), expected)
        assert_equal(receipt.rsplit("\n", 1)[0], previous)
        assert_equal(f.sql("SELECT COUNT(*) FROM media_asset", db), "0")
        insert = "INSERT INTO media_asset(path,name,size_bytes,width,height,mime) VALUES "
        paths = ["/file/A.png", "/file/a.png", "/file/a.png ", "/file/á.png"]
        f.sql(insert + ",".join(f"('{p}','fixture',4294967296,3,2,'image/png')" for p in reversed(paths)), db)
        assert_equal(f.sql("SELECT HEX(path) FROM media_asset ORDER BY path", db),
                     "\n".join(p.encode().hex().upper() for p in paths))
        assert_equal(f.sql("SELECT COUNT(*) FROM media_asset WHERE path='/file/a.png' AND id>0 AND pinned=0 "
                           "AND size_bytes=4294967296 AND created_at=updated_at", db), "1")
        assert_equal(f.sql("SELECT COUNT(*) FROM media_asset WHERE path REGEXP '^/file/[A-Z][.]png$'", db), "1")
        f.sql(insert + "('/file/a.png','duplicate',1,1,1,'image/png')", db,
              reject="ERROR 1062", stage="reject exact path duplicate")
        f.sql(insert + "(REPEAT('😀',512),'512-char',1,1,1,'image/png'),"
              "(CONCAT(REPEAT('😀',511),'😁'),'512-char-sibling',1,1,1,'image/png')", db)
        assert_equal(f.sql("SELECT COUNT(*) FROM media_asset WHERE CHAR_LENGTH(path)=512 "
                           "AND OCTET_LENGTH(path)=2048", db), "2")
        f.sql("UPDATE media_asset SET updated_at='2002-01-02' WHERE path='/file/a.png'; "
              "UPDATE media_asset SET pinned=1,name='fixture-edited' WHERE path='/file/a.png'", db)
        assert_equal(f.sql("SELECT COUNT(*) FROM media_asset WHERE path='/file/a.png' AND pinned=1 "
                           "AND updated_at > '2002-01-02'", db), "1")
        snapshot = ("SELECT id,HEX(path),HEX(name),size_bytes,width,height,mime,pinned,created_at,updated_at "
                    "FROM media_asset ORDER BY path")
        saved = f.sql(snapshot, db)
        f.sql(v017, db, stage="replay V017")
        assert_equal(f.sql(snapshot, db), saved)
        assert_equal(f.sql(RECEIPTS, db), receipt)
        assert_equal(f.sql("SELECT name FROM category WHERE id=901", db), "fixture-original")
        if check:
            check(migrated=True)  # 1.38.0 rollback leaves the additive table intact.
        reconciliation = audit(f.cid, db, runner=lambda _, sql: f.sql(sql, db))
        assert_equal((reconciliation["passed"], len(reconciliation["checks"]),
                      reconciliation["totalViolations"]), (True, 12, 0))
        mode = {0: "SQL only; both JARs not tested",
                1: "old JAR SELECT-only preflight passed; new JAR not tested",
                2: "old/new JAR SELECT-only preflight passed"}[len(jars or ())]
        print(f"PASS {image}: exact paths, additive upgrade/replay, 12/12 finance zero violations; {mode}", flush=True)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--image", action="append",
                     help=f"cached official image (SQL-only override); default: both {', '.join(IMAGES)}")
    mode = cli.add_mutually_exclusive_group()
    mode.add_argument("--sql-only", action="store_true", help="intentionally skip JAR checks (not a release gate)")
    mode.add_argument("--old-only", action="store_true", help="verify rollback JAR only (not a release gate)")
    for which in ("old", "new"):
        cli.add_argument(f"--{which}-jar", type=Path)
        cli.add_argument(f"--{which}-sha256")
    cli.add_argument("--java-image", help="cached Java runtime image; never pulled")
    args = cli.parse_args()
    if args.sql_only:
        if any((args.old_jar, args.new_jar, args.old_sha256, args.new_sha256, args.java_image)):
            cli.error("--sql-only cannot be combined with JAR or Java image options")
    elif args.image:
        cli.error("JAR checks must run both default MySQL versions; --image is SQL-only")
    if args.old_only and (args.new_jar or args.new_sha256):
        cli.error("--old-only cannot be combined with candidate JAR options")
    files = (args.old_jar,) if args.old_only else (args.old_jar, args.new_jar)
    hashes = (args.old_sha256,) if args.old_only else (args.old_sha256, args.new_sha256)
    if not args.sql_only and (not all(files) or not args.java_image or
                             not all(re.fullmatch(r"[0-9a-f]{64}", sha or "") for sha in hashes)):
        cli.error("provide a JAR and lowercase SHA-256 for each selected version, and --java-image")
    schema.check()
    steps = [step for step in schema.plan() if step["id"] <= STEP]
    assert_equal([step["id"] for step in steps[-2:]], ["mysql/V016", STEP])
    batch = schema.render()
    v016_sql = (ROOT / steps[-2]["file"]).read_text("utf-8")
    predecessor, separator, _ = batch.partition(v016_sql)
    if not separator:
        raise ValueError("canonical V015 prefix not found")
    predecessor += "DO RELEASE_LOCK(@delta_lock);\n"
    docker = docker_cli()
    runtime, jars = None, None
    if not args.sql_only:
        jars = tuple(file.resolve(strict=True) for file in files)
        inventory = "".join(line for line in schema.contract().splitlines(keepends=True)
                            if not any(step["file"] in line for step in schema.plan() if step["id"] > STEP))
        old_inventory = "".join(line for line in inventory.splitlines(keepends=True)
                                if not line.rstrip("\n").endswith("\t" + steps[-1]["file"]))
        validate_package(jars[0], hashes[0], "1.38.0", old_inventory)
        print(f"verified package SHA-256: 1.38.0={hashes[0]}", flush=True)
        if not args.old_only:
            validate_package(jars[1], hashes[1], "1.39.0", inventory)
            print(f"verified package SHA-256: 1.39.0={hashes[1]}", flush=True)
        runtime = image_id(docker, args.java_image)
    for image in args.image or IMAGES:
        verify(docker, image, steps, predecessor, runtime, jars)


if __name__ == "__main__":
    main()
