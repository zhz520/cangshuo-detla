"""Own a new local MySQL 8.4 container; never attach to a service, published tenant or existing schema.
Needs an already cached Docker image, JDK 17 and the repository's cached Connector/J. No pulls or Maven downloads.
"""
from __future__ import annotations

import argparse
from collections import Counter
from contextlib import contextmanager
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
import tempfile
import time
import uuid

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "deploy/migration"))
import canonical_schema as schema

IMAGE = "mysql:8.4.4"
LABEL = "delta.qa.p2a-owner"
JAVA = ROOT / "delta-game/delta-admin/src"
PACKAGE = "com/delta/admin/config"


def run(argv, *, data=None, env=None, timeout=90):
    return subprocess.run(argv, input=data, capture_output=True, text=True, encoding="utf-8", errors="replace",
                          env=env, timeout=timeout)


def checked(argv, **kwargs):
    result = run(argv, **kwargs)
    if result.returncode:
        # No environment, SQL text, CLI credentials or data rows in diagnostics.
        raise RuntimeError(f"failed {Path(str(argv[0])).name} (exit {result.returncode})")
    return result.stdout.strip()


def docker_cli():
    host = os.environ.get("DOCKER_HOST")
    if not host:
        context = checked(["docker", "context", "show"])
        host = checked(["docker", "context", "inspect", context, "--format", '{{(index .Endpoints "docker").Host}}'])
    if not (host.startswith("unix:///") or re.fullmatch(r"npipe:////\./pipe/[\w.-]+", host)):
        raise RuntimeError("only a local Unix socket / Windows named pipe is allowed")
    return ["docker", "--host", host]


def local_image_id(docker, image):
    # The CI default matches its existing image cache. A local developer may have a different patch.
    if not re.fullmatch(r"mysql:8\.4\.(0|[1-9][0-9]*)", image):
        raise ValueError("expected an explicit mysql:8.4.<patch> tag in the local cache")
    ident = checked(docker + ["image", "inspect", "--format", "{{.Id}}", image])
    if not re.fullmatch("sha256:[a-f0-9]{64}", ident):
        raise RuntimeError("unproven local image identity")
    return ident


class Fixture:
    def __init__(self, docker, cid, owner):
        if not re.fullmatch("[a-f0-9]{64}", cid) or not re.fullmatch("[a-f0-9]{32}", owner):
            raise RuntimeError("unproven fixture identity; no cleanup attempted")
        self.docker, self.cid, self.owner = docker, cid, owner
        self.names = set()

    def prove(self):
        output = checked(self.docker + ["inspect", "--type", "container", "--format",
                         '{{.Id}} {{index .Config.Labels "' + LABEL + '"}}', self.cid])
        if output != f"{self.cid} {self.owner}":
            raise RuntimeError("ownership changed; refusing access/cleanup")

    def sql(self, sql, db=None, *, reject=None, stage="fixture SQL"):
        self.prove()
        if db is not None and db not in self.names:
            raise RuntimeError("schema not created by this run")
        cmd = self.docker + ["exec", "-i", self.cid, "mysql", "--no-defaults", "--protocol=SOCKET",
                            "-uroot", "--default-character-set=utf8mb4", "-BN"] + ([db] if db else [])
        result = run(cmd, data=sql)
        if reject:
            if result.returncode == 0 or reject not in result.stderr:
                raise RuntimeError("expected rejection not observed: " + stage)
        elif result.returncode:
            err = re.search(r"ERROR (\d+).*?at line (\d+)", result.stderr)
            raise RuntimeError(f"{stage}: mysql failed (code/line {err.groups() if err else 'unavailable'})")
        return result.stdout.strip()

    def create_schema(self, suffix=""):
        if suffix not in ("", "_legacy"):
            raise ValueError("invalid fixture suffix")
        name = "delta_p2a_" + self.owner + suffix
        self.sql(f"CREATE DATABASE {name} CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci")
        self.names.add(name)  # CREATE without IF NOT EXISTS authoritatively proved a new schema.
        return name


@contextmanager
def new_fixture(image):
    docker = docker_cli()
    ident = local_image_id(docker, image)
    owner = uuid.uuid4().hex
    cid = checked(docker + ["create", "--pull=never", "--label", f"{LABEL}={owner}", "--cpus=1",
                            "--memory=768m", "--memory-swap=768m", "--pids-limit=128",
                            "--publish", "127.0.0.1::3306", "--tmpfs", "/var/lib/mysql:rw,nosuid,nodev,size=384m",
                            "--tmpfs", "/tmp:rw,nosuid,nodev,size=32m",
                            "-e", "MYSQL_ALLOW_EMPTY_PASSWORD=yes", "-e", "MYSQL_ROOT_HOST=localhost", ident, "mysqld",
                            "--innodb-buffer-pool-size=64M", "--innodb-redo-log-capacity=32M", "--max-connections=12",
                            "--performance-schema=OFF", "--mysqlx=OFF", "--skip-log-bin"])
    f = Fixture(docker, cid, owner)
    try:
        f.prove()
        limits = checked(docker + ["inspect", "--type", "container", "--format",
                         "{{.HostConfig.NanoCpus}} {{.HostConfig.Memory}} {{.HostConfig.MemorySwap}} {{.HostConfig.PidsLimit}}", cid])
        if limits != "1000000000 805306368 805306368 128":
            raise RuntimeError("fixture resource limits not applied; refusing to start")
        print(f"owned container: id={cid} {LABEL}={owner} image={image} {ident}; "
              "1 CPU, 768 MiB, no additional swap, 128 PIDs", flush=True)
        checked(docker + ["start", cid])
        # A MySQL entrypoint initially runs a socket-only bootstrap server. Wait for the final TCP server.
        for _ in range(90):
            if run(docker + ["exec", cid, "mysqladmin", "--no-defaults", "--protocol=TCP", "-h127.0.0.1", "ping"]).returncode == 0:
                break
            time.sleep(1)
        else:
            raise RuntimeError("fixture MySQL not ready")
        version = f.sql("SELECT VERSION()")
        if version.split("-")[0] != image.split(":")[1]:
            raise RuntimeError("runtime MySQL version differs from the selected local patch")
        print("owned ephemeral server:", version, flush=True)
        yield f
    finally:
        f.prove()
        checked(docker + ["rm", "-f", "-v", cid])  # Only the exact ID and owner nonce created above.
        if checked(docker + ["ps", "-aq", "--no-trunc", "--filter", f"id={cid}"]):
            raise RuntimeError("owned container still present after removal")
        print("removed owned container:", cid, flush=True)


def verify(connector, image=IMAGE):
    schema.check()
    with tempfile.TemporaryDirectory(prefix="mysql84-schema-classes-") as temp:
        jhome = Path(os.environ["JAVA_HOME"]) / "bin"
        ext = ".exe" if os.name == "nt" else ""
        sources = [JAVA / "main/java" / PACKAGE / "MysqlSchemaValidator.java",
                   JAVA / "test/java" / PACKAGE / "MysqlSchemaFixture.java"]
        checked([jhome / ("javac" + ext), "-J-XX:ActiveProcessorCount=1", "-J-Xmx160m", "--release", "17",
                 "-encoding", "UTF-8", "-d", temp, *sources])
        with new_fixture(image) as f:
            db, legacy = f.create_schema(), f.create_schema("_legacy")
            port = checked(f.docker + ["port", f.cid, "3306/tcp"])
            m = re.fullmatch(r"127\.0\.0\.1:(\d+)", port)
            if not m:
                raise RuntimeError("fixture port is not loopback-only")
            secret = secrets.token_hex(24)
            grants = [n.replace("_", "\\_") for n in (db, legacy)]
            f.sql(f"CREATE USER 'schema_reader'@'%' IDENTIFIED BY '{secret}';"
                  + "".join(f"GRANT SELECT ON \x60{n}\x60.* TO 'schema_reader'@'%';" for n in grants))
            def validate(name, *expected_errors, exact=True):
                f.prove()
                args = [jhome / ("java" + ext), "-XX:ActiveProcessorCount=1", "-Xmx128m", "-cp", temp + os.pathsep + str(connector),
                        "com.delta.admin.config.MysqlSchemaFixture", m[1], name, str(ROOT / schema.INVENTORY),
                        "exact" if exact else "compatible"]
                res = run(args, env={**os.environ, "P2A_FIXTURE_AUTH": secret})
                if expected_errors:
                    if not res.returncode or any(text not in res.stderr for text in expected_errors):
                        raise RuntimeError("missing-object validator negative test failed: " + ", ".join(expected_errors))
                elif res.returncode:
                    mismatch = next((line for line in res.stderr.splitlines() if "schema mismatch" in line), "")
                    raise RuntimeError("JDBC validator failed: " + (mismatch[:1900] or "connection/metadata error"))
            batch = schema.render()
            f.sql(batch, db, stage="empty baseline + all deltas")
            levels = ("SELECT id,HEX(name),sort_order,status,deleted,created_at,updated_at "
                      "FROM player_level ORDER BY id")
            assert_equal(f.sql("SELECT GROUP_CONCAT(id ORDER BY id) FROM player_level", db), "1,2,3")
            f.sql("DELETE FROM player_level WHERE id=2; UPDATE player_level SET status=0, name='fixture' WHERE id=3", db)
            customized = f.sql(levels, db)
            validate(db)
            validate(db, exact=False)  # Also exercise the less strict legacy-name policy used at startup.
            counts = f.sql("SELECT (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() "
                           "AND table_type='BASE TABLE'),(SELECT COUNT(*) FROM information_schema.columns "
                           "WHERE table_schema=DATABASE()),(SELECT COUNT(DISTINCT table_name,index_name) "
                           "FROM information_schema.statistics WHERE table_schema=DATABASE()),"
                           "(SELECT COUNT(*) FROM schema_migrations WHERE source='CANONICAL' AND id LIKE 'mysql/%')", db)
            expected = Counter(row.split("\t", 1)[0] for row in schema.contract().splitlines())
            assert_equal(counts, "\t".join(str(expected[k]) for k in "TCIR"))
            print("PASS: exact inventory and production-mode SELECT-only JDBC; tables/columns/indexes/receipts:",
                  "/".join(counts.split("\t")), flush=True)
            f.sql("UPDATE staff_role SET name='fixture custom' WHERE code='CS'; "
                  "UPDATE schema_migrations SET applied_at='2002-01-02' WHERE source='CANONICAL'; "
                  "INSERT INTO schema_migrations(id,checksum,source) VALUES ('old-record',REPEAT('a',64),'STARTUP');", db)
            f.sql(batch, db, stage="idempotent replay")
            assert_equal(f.sql(levels, db), customized)
            validate(db)
            assert_equal(f.sql("SELECT COUNT(*) FROM staff_role WHERE name='fixture custom'", db), "1")
            assert_equal(f.sql("SELECT COUNT(*) FROM schema_migrations WHERE applied_at='2002-01-02' AND source='CANONICAL'", db), str(len(schema.STEPS)))
            assert_equal(f.sql("SELECT COUNT(*) FROM schema_migrations WHERE id='old-record'", db), "1")
            print("PASS: replay preserves synthetic custom data, receipt timestamps and historical receipt", flush=True)
            v009 = schema.render(step_id="mysql/V009")
            v010 = schema.render(step_id="mysql/V010")
            v011 = schema.render(step_id="mysql/V011")
            v012 = schema.render(step_id="mysql/V012")
            v013 = schema.render(step_id="mysql/V013")
            increment = schema.render(step_id="mysql/V008")
            legal_keys = "'user_agreement','privacy_policy','about_us'"
            legal_complete = ("SELECT COUNT(*) FROM content_config WHERE config_key IN (" + legal_keys
                              + ") AND CHAR_LENGTH(config_value)>100")
            assert_equal(f.sql(legal_complete, db), "3")
            f.sql(increment, db, reject="delta_guard_no_successors", stage="do not replay an earlier step")
            # Only our isolated fixture simulates a V009 installation with mixed legal content.
            f.sql("DELETE FROM schema_migrations WHERE id IN ('mysql/V011','mysql/V012','mysql/V013','mysql/V014','mysql/V015','mysql/V016','mysql/V017','mysql/V018','mysql/V019','mysql/V020'); "
                  "ALTER TABLE `order` DROP INDEX idx_order_hall_created, COMMENT=''; "
                  "ALTER TABLE chat_session DROP INDEX idx_chat_session_peer_recent, COMMENT=''; "
                  "ALTER TABLE `user` COMMENT=''; ALTER TABLE product COMMENT=''; "
                  "ALTER TABLE payment COMMENT=''; ALTER TABLE `transaction` COMMENT=''; "
                  "ALTER TABLE order_settlement_ledger COMMENT=''; "
                  "DROP TABLE media_asset, product_addon, order_batch, wechat_login_identity, wechat_role_notice_recipient, user_profile_review; "
                  "DELETE FROM sys_config WHERE config_key='migration.v020.wechat_backfilled'; "
                  "ALTER TABLE `order` DROP INDEX idx_order_batch_no, DROP COLUMN addon_info, "
                  "DROP COLUMN addon_amount, DROP COLUMN preferred_time, DROP COLUMN batch_no; "
                  "ALTER TABLE category DROP COLUMN icon_radius_enabled, DROP COLUMN icon_radius; "
                  "ALTER TABLE `user` DROP COLUMN manual_membership_level_id; "
                  "ALTER TABLE `user` DROP COLUMN bio, DROP COLUMN public_show_reviews, DROP COLUMN public_show_follows; "
                  "ALTER TABLE review DROP INDEX idx_review_public_author; "
                  "ALTER TABLE product DROP COLUMN card_media; "
                  "ALTER TABLE review DROP COLUMN anonymous, DROP COLUMN display_nickname; ALTER TABLE player DROP COLUMN review_count; "
                  "INSERT INTO review (order_id,user_id,player_id,product_id,rating,content) "
                  "VALUES (5501,1,1,1,5,'legacy-existing'); "
                  "INSERT INTO player (id,openid,nickname) VALUES (1,'fixture-review','fixture')", db)
            additions = [line.split("\t") for line in schema.contract().splitlines()
                         if line.endswith(schema.STEPS[9])]
            for kind, table, name, _, _ in sorted(additions, reverse=True):
                if kind not in {"C", "I"}:
                    continue
                if not all(re.fullmatch(r"\w+", n) for n in (table, name)):
                    raise RuntimeError("unexpected V010 fixture member")
                f.sql(f"ALTER TABLE `{table}` DROP {'INDEX' if kind == 'I' else 'COLUMN'} `{name}`", db)
            f.sql("DELETE FROM schema_migrations WHERE id IN ('mysql/V009','mysql/V010'); "
                  "UPDATE content_config SET config_value='<h2>Fixture Custom</h2><p>retain bytes  </p>', "
                  "remark='keep', updated_at='2002-01-02' WHERE config_key='user_agreement'; "
                  "UPDATE content_config SET config_value=CONCAT('  ', CHAR(9,10,13), '  ') WHERE config_key='privacy_policy'; "
                  "DELETE FROM content_config WHERE config_key='about_us'; "
                  "ALTER TABLE `order` DROP COLUMN deleted, "
                  "DROP COLUMN order_source; ALTER TABLE wechat_notice_queue DROP INDEX idx_wechat_notice_refund, DROP COLUMN refund_request_id; "
                  "ALTER TABLE sms_notice_queue DROP INDEX idx_sms_notice_refund, DROP COLUMN refund_request_id; UPDATE sys_config SET config_value='false' "
                  "WHERE config_key='chat.sms_remind.enabled'; "
                  "INSERT INTO `order`(order_no,user_id,product_id,product_name,amount,game_account) "
                  "VALUES('fixture-existing',1,1,'fixture',12.34,'fixture');", db)
            f.sql("DELETE FROM schema_migrations WHERE id='mysql/V008'; ALTER TABLE admin DROP COLUMN phone_unique; "
                  "ALTER TABLE invite_relation DROP INDEX idx_invite_relation_inviter; "
                  "ALTER TABLE invite_reward_debt DROP INDEX idx_invite_reward_debt_inviter; "
                  "INSERT INTO admin(username,password,role,phone) VALUES "
                  "('fixture_a','x','fixture','111'),('fixture_b','x','fixture','111')", db)
            f.sql(v009, db, reject="delta_guard_complete_predecessors", stage="V009 requires V008")
            f.sql(increment, db, reject="delta_guard_admin_phone", stage="no repair on ambiguous phones")
            assert_equal(f.sql("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() "
                               "AND table_name='admin' AND column_name='phone_unique'", db), "0")
            f.sql("UPDATE admin SET phone='' WHERE username='fixture_b'", db)
            for _ in range(2):
                f.sql(increment, db, stage="V008 only and safe replay")
            f.sql(v010, db, reject="delta_guard_complete_predecessors", stage="V010 requires V009")
            for _ in range(2):
                f.sql(v009, db, stage="V009 only and safe replay")
            assert_equal(f.sql("SELECT order_source,deleted,amount FROM `order` WHERE order_no='fixture-existing'", db),
                         "ONLINE\t0\t12.34")
            assert_equal(f.sql("SELECT config_value FROM sys_config WHERE config_key='chat.sms_remind.enabled'", db), "false")
            print("PASS: V009 requires V008, default columns + existing order and disabled SMS preserved", flush=True)
            f.sql(v010, db, stage="V010 with existing, whitespace-only, and absent legal rows")
            assert_equal(f.sql(legal_complete, db), "2")  # Existing custom text deliberately shorter.
            legal_snapshot = ("SELECT id,config_key,HEX(config_value),HEX(remark),created_at,updated_at FROM content_config "
                              f"WHERE config_key IN ({legal_keys}) ORDER BY config_key")
            custom_id = f.sql("SELECT HEX(config_value),remark,updated_at FROM content_config "
                              "WHERE config_key='user_agreement'", db)
            want = "<h2>Fixture Custom</h2><p>retain bytes  </p>".encode().hex().upper()
            assert_equal(custom_id, want + "\tkeep\t2002-01-02 00:00:00")
            snapshot = f.sql(legal_snapshot, db)
            receipts = f.sql("SELECT id,checksum,source,applied_at FROM schema_migrations "
                             "WHERE id LIKE 'mysql/%' ORDER BY id", db)
            f.sql(v010, db, stage="V010 safe replay")
            assert_equal(f.sql(legal_snapshot, db), snapshot)
            assert_equal(f.sql("SELECT id,checksum,source,applied_at FROM schema_migrations "
                               "WHERE id LIKE 'mysql/%' ORDER BY id", db), receipts)
            print("PASS: V010 predecessor guard, fresh defaults, missing/blank rows filled, exact custom bytes and replay retained",
                  flush=True)
            f.sql(v011, db, stage="V011 public-by-default upgrade")
            assert_equal(f.sql("SELECT anonymous,content FROM review WHERE order_id=5501", db), "0\tlegacy-existing")
            f.sql("INSERT INTO review (order_id,user_id,player_id,product_id,rating,content,anonymous) "
                  "VALUES (5502,1,1,1,4,'new-anonymous',1)", db)
            # An interrupted/partial upgrade shouldn't erase explicit anonymous selections.
            f.sql("ALTER TABLE review MODIFY anonymous INT NULL DEFAULT NULL; "
                  "UPDATE review SET anonymous=NULL WHERE order_id=5501", db)
            for _ in range(2):
                f.sql(v011, db, stage="V011 normalize and replay")
            assert_equal(f.sql("SELECT GROUP_CONCAT(anonymous ORDER BY order_id) FROM review", db), "0,1")
            assert_equal(f.sql("SELECT review_count FROM player WHERE id=1", db), "2")
            assert_equal(f.sql("SELECT DATA_TYPE,IS_NULLABLE,COLUMN_DEFAULT FROM information_schema.columns "
                               "WHERE table_schema=DATABASE() AND table_name='review' AND column_name='anonymous'", db),
                         "tinyint\tNO\t0")
            f.sql(v012, db, stage="V012 additive card preview field")
            assert_equal(f.sql("SELECT COLUMN_TYPE,IS_NULLABLE FROM information_schema.columns "
                               "WHERE table_schema=DATABASE() AND table_name='product' AND column_name='card_media'", db),
                         "varchar(256)\tYES")
            f.sql(v012, db, stage="V012 replay")
            validate(db, "C:user.bio", "V013__public_user_home.sql", exact=False)
            f.sql("INSERT INTO `user`(openid) VALUES('fixture-v013-existing')", db)
            f.sql(v013, db, stage="V013 business user migration")
            prefs = "SELECT bio,public_show_reviews,public_show_follows FROM `user` WHERE openid='fixture-v013-existing'"
            assert_equal(f.sql(prefs, db), "NULL\t1\t1")
            f.sql("UPDATE `user` SET bio='fixture bio',public_show_reviews=0,public_show_follows=0 "
                  "WHERE openid='fixture-v013-existing'", db)
            f.sql(v013, db, stage="V013 replay preserves opt-outs")
            assert_equal(f.sql(prefs, db), "fixture bio\t0\t0")
            validate(db, "C:user.manual_membership_level_id", "C:category.icon_radius_enabled", exact=False)
            f.sql("INSERT INTO category(name) VALUES('fixture-v014')", db)
            v014 = schema.render(step_id="mysql/V014")
            f.sql(v014, db, stage="V014 on existing user and category")
            corners = "SELECT icon_radius_enabled,icon_radius FROM category WHERE name='fixture-v014'"
            override = "SELECT manual_membership_level_id FROM `user` WHERE openid='fixture-v013-existing'"
            assert_equal(f.sql(corners, db), "1\tNULL")
            assert_equal(f.sql(override, db), "NULL")
            f.sql("UPDATE category SET icon_radius_enabled=0,icon_radius=14 WHERE name='fixture-v014'; "
                  "UPDATE `user` SET manual_membership_level_id=123 WHERE openid='fixture-v013-existing'", db)
            f.sql(v014, db, stage="V014 replay")
            assert_equal(f.sql(corners, db), "0\t14")
            assert_equal(f.sql(override, db), "123")
            v015 = schema.render(step_id="mysql/V015")
            assert_equal(f.sql("SELECT COUNT(*) FROM schema_migrations WHERE id='mysql/V015'", db), "0")
            f.sql(v015, db, stage="V015 risk observation tables")
            f.sql("INSERT INTO grab_risk_event(player_id,order_id,event_type,occurred_at,status) "
                  "VALUES(13504001,13504002,'CAPTCHA_REJECTED',NOW(),'OPEN')", db)
            f.sql(v015, db, stage="V015 replay")
            assert_equal(f.sql("SELECT COUNT(*) FROM grab_risk_event WHERE player_id=13504001", db), "1")
            assert_equal(f.sql("SELECT COUNT(*) FROM schema_migrations WHERE id='mysql/V016'", db), "0")
            v016 = schema.render(step_id="mysql/V016")
            f.sql(v016, db, stage="V016 product rules and wheel tables")
            f.sql("INSERT INTO product(category_id,name,price) SELECT id,'fixture-v016',20.00 FROM category WHERE name='fixture-v014'",db)
            defaults = "SELECT min_order_quantity,max_order_quantity,virtual_sales,show_sales,price_hike_enabled,lucky_wheel_enabled FROM product WHERE name='fixture-v016'"
            assert_equal(f.sql(defaults, db), "1\t0\t0\t1\t0\t0")
            f.sql("UPDATE product SET min_order_quantity=2,max_order_quantity=4,virtual_sales=11 WHERE name='fixture-v016'",db)
            f.sql(v016, db, stage="V016 replay preserves explicit rule settings")
            assert_equal(f.sql(defaults, db), "2\t4\t11\t1\t0\t0")
            print("PASS: V016 defaults and replay preserve customer-configured product rules", flush=True)
            assert_equal(f.sql("SELECT COUNT(*) FROM schema_migrations WHERE id='mysql/V017'", db), "0")
            v017 = schema.render(step_id="mysql/V017")
            f.sql(v017, db, stage="V017 tenant media metadata")
            f.sql("INSERT INTO media_asset(path,name,size_bytes,width,height,mime,pinned) VALUES "
                  "('/file/a.png','fixture pinned',1024,10,10,'image/png',TRUE)", db)
            f.sql(v017, db, stage="V017 replay preserves edited media metadata")
            assert_equal(f.sql("SELECT COUNT(*) FROM media_asset WHERE path='/file/a.png' AND pinned=1", db), "1")
            print("PASS: V017 media table additive and replay preserves rows", flush=True)
            assert_equal(f.sql("SELECT COUNT(*) FROM schema_migrations WHERE id='mysql/V018'", db), "0")
            v018 = schema.render(step_id="mysql/V018")
            for stage in ("apply V018 on legacy fixture", "V018 replay"):
                f.sql(v018, db, stage=stage)
                assert_equal(f.sql("SELECT COUNT(*) FROM media_asset WHERE path='/file/a.png' AND pinned=1", db), "1")
            print("PASS: V018 legacy upgrade and replay preserve existing media row", flush=True)
            validate(db, "V019__product_addons_and_order_batches.sql", exact=False)
            v019 = schema.render(step_id="mysql/V019")
            f.sql(v019, db, stage="V019 add commerce schema")
            f.sql("INSERT INTO order_batch(batch_no,user_id,total_amount,item_count) "
                  "VALUES('fixture-batch',1,17.50,1); "
                  "INSERT INTO product_addon(product_id,name,price) VALUES(1,'fixture-addon',7.50)", db)
            f.sql(v019, db, stage="V019 replay")
            assert_equal(f.sql("SELECT total_amount,item_count FROM order_batch WHERE batch_no='fixture-batch'", db),
                         "17.50\t1")
            assert_equal(f.sql("SELECT price,revision FROM product_addon WHERE name='fixture-addon'", db), "7.50\t1")
            print("PASS: V019 required at startup, additive upgrade and replay preserve commerce rows", flush=True)
            validate(db, "V020__wechat_login_decouple_and_legal.sql", exact=False)
            f.sql("INSERT INTO sys_config(config_key,config_value) VALUES ('wechat.official.app_id','fixture-v020') "
                  "ON DUPLICATE KEY UPDATE config_value='fixture-v020'; "
                  "INSERT INTO sys_config(config_key,config_value) VALUES ('wechat.official.app_secret','fixture-only') ON DUPLICATE KEY UPDATE config_value='fixture-only'; "
                  "INSERT INTO `user`(id,openid,phone) VALUES(8801,'v020-user-8801','13800008801'),(8802,'v020-user-8802','13800008802'); "
                  "INSERT INTO wechat_official_binding(user_type,user_id,openid) VALUES('USER',8801,'fixture-login'),('USER',8802,'fixture-notice'); "
                  "INSERT INTO wechat_notice_recipient VALUES('managed-test','CS',8803,'fixture-staff'),('fixture-v020','USER',8801,'inactive-different'),('fixture-v020','CS',8805,'inactive-only')", db)
            v020 = schema.render(step_id="mysql/V020")
            f.sql(v020, db, stage="V020 additive role recipients")
            assert_equal(f.sql("SELECT (SELECT COUNT(*) FROM wechat_role_notice_recipient WHERE app_id='fixture-v020' AND openid IN ('inactive-only','inactive-different')), "
                               "(SELECT COUNT(*) FROM wechat_role_notice_recipient WHERE app_id='fixture-v020' AND user_type='USER' AND user_id=8801 AND openid='fixture-login'), "
                               "(SELECT COUNT(*) FROM wechat_notice_recipient WHERE app_id='fixture-v020' AND openid IN ('inactive-only','inactive-different'))", db),
                         "0\t1\t2")
            assert_equal(f.sql("SELECT COUNT(*) FROM wechat_login_identity i JOIN `user` u ON u.id=i.user_id "
                               "WHERE i.app_id='fixture-v020' AND i.legacy_phone_guard=SHA2(CONCAT(i.user_id,':',i.openid,':',u.phone),256)",db),"2")
            f.sql("DELETE FROM wechat_login_identity WHERE user_id=8801; "
                  "DELETE FROM wechat_official_binding WHERE user_type='USER' AND user_id=8801; "
                  "DELETE FROM wechat_role_notice_recipient WHERE app_id='fixture-v020' AND user_id=8802; "
                  "INSERT INTO wechat_role_notice_recipient VALUES('fixture-v020','PLAYER',8804,'fixture-login')", db)
            f.sql(v020, db, stage="V020 replay after independent revocations")
            assert_equal(f.sql("SELECT (SELECT COUNT(*) FROM wechat_login_identity WHERE user_id=8801),"
                               "(SELECT COUNT(*) FROM wechat_login_identity WHERE user_id=8802),"
                               "(SELECT COUNT(*) FROM wechat_role_notice_recipient WHERE user_id=8802),"
                               "(SELECT COUNT(*) FROM wechat_role_notice_recipient WHERE openid='fixture-login'),"
                               "(SELECT COUNT(*) FROM wechat_role_notice_recipient WHERE app_id='managed-test' AND user_id=8803)", db),
                         "0\t1\t0\t2\t1")
            print("PASS: V014 defaults and replay preserve category settings and customer override", flush=True)
            print("PASS: V013 on business user, required at startup, historical defaults and both opt-outs preserved on replay",
                  flush=True)
            validate(db)
            validate(db, exact=False)
            print("PASS: V012 nullable card preview override and exact validated replay", flush=True)
            print("PASS: V011 historical reviews are public, explicit anonymity is preserved, and replay repairs schema drift",
                  flush=True)
            assert_equal(f.sql("SELECT COUNT(*) FROM admin WHERE phone_unique='111'", db), "1")
            f.sql("ALTER TABLE guest_checkout_profile MODIFY created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP", db)
            validate(db, exact=False)
            validate(db, "C:guest_checkout_profile.created_at")
            f.sql("ALTER TABLE guest_checkout_profile MODIFY created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP", db)
            print("PASS: V008 only, duplicate guard, repeat, generated value and exact/nonexact boundary", flush=True)
            f.sql("ALTER TABLE product DROP COLUMN service_notice", db)
            validate(db, "C:product.service_notice", "V002__additions.sql", exact=False)
            assert_equal(f.sql("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() "
                               "AND table_name='product' AND column_name='service_notice'", db), "0")
            f.sql(batch, db, stage="explicit additive repair")
            f.sql("ALTER TABLE order_sku_hold DROP INDEX idx_order_sku_hold_sku, ADD INDEX idx_order_sku_hold_sku(released_at)", db)
            validate(db, "I:order_sku_hold.idx_order_sku_hold_sku", "V002__additions.sql", exact=False)
            f.sql("RENAME TABLE workbench_receipt TO fixture_saved_receipt", db)
            validate(db, "workbench_receipt", "V001__baseline.sql", exact=False)
            f.sql("UPDATE schema_migrations SET checksum=REPEAT('0',64) WHERE id='mysql/V002'", db)
            f.sql(batch, db, reject="delta_guard_receipts", stage="reject altered receipt before writes")
            print("PASS: missing column/table, wrong index and altered receipt detected without startup repair", flush=True)
            # An existing, unreceipted catalog may never be initialized implicitly.
            f.sql((ROOT / schema.DIR / schema.STEPS[0]).read_text("utf-8"), legacy)
            f.sql(batch, legacy, reject="delta_guard_review_legacy", stage="require reviewed adoption")
            f.sql("CREATE UNIQUE INDEX uk_coupon_user_template ON user_coupon(template_id,user_id); "
                  "CREATE UNIQUE INDEX uk_id1_id2 ON chat_session(id1,id2); "
                  "INSERT INTO wechat_official_binding VALUES('USER',1,'fixture-a'),('ADMIN',2,'fixture-a'); "
                  "INSERT INTO wechat_official_binding_conflict_backup(user_type,user_id,openid,archived_at) "
                  "VALUES('USER',1,'fixture-a','2002-01-02')", legacy)
            for _ in range(2):
                f.sql(schema.render(adopt=True), legacy, reject="delta_guard_binding_conflicts",
                      stage="archive conflicts across collations without choosing an owner")
                for table in ("wechat_official_binding", "wechat_official_binding_conflict_backup"):
                    assert_equal(f.sql("SELECT COUNT(*) FROM " + table + " WHERE openid='fixture-a' AND "
                                       "((user_type='USER' AND user_id=1) OR (user_type='ADMIN' AND user_id=2))", legacy), "2")
                assert_equal(f.sql("SELECT COUNT(*) FROM wechat_official_binding_conflict_backup "
                                   "WHERE user_type='USER' AND user_id=1 AND archived_at='2002-01-02'", legacy), "1")
            print("PASS: repeated conflict rejection preserves both bindings and the original archive timestamp", flush=True)
            # Simulate a reviewed correction on OUR synthetic rows only. A migration must never choose an owner.
            f.sql("UPDATE wechat_official_binding SET openid='fixture-b' WHERE user_type='ADMIN' AND user_id=2", legacy)
            f.sql("INSERT INTO player_level(id,name,sort_order,status,deleted) "
                  "VALUES(6,'custom',80,0,0),(17,'retired',5,0,1)", legacy)
            prior_levels = f.sql(levels, legacy)
            f.sql(schema.render(adopt=True), legacy)
            assert_equal(f.sql(levels, legacy), prior_levels)
            f.sql("DELETE FROM player_level", legacy)  # Deliberately empty tenant dictionary (fixture only).
            for mode in (schema.render(adopt=True), batch):
                f.sql(mode, legacy)
                assert_equal(f.sql("SELECT COUNT(*) FROM player_level", legacy), "0")
            print("PASS: new install levels 1,2,3; edited, disabled, deleted and empty dictionaries preserved", flush=True)
            validate(legacy)
            f.sql("CREATE UNIQUE INDEX uk_coupon_user_template ON user_coupon(template_id,user_id)", legacy)
            validate(legacy, "F:user_coupon.uk_coupon_user_template", "V004__obsolete_keys.sql", exact=False)
            f.sql((ROOT / schema.FORBIDDEN["user_coupon", "uk_coupon_user_template"]).read_text("utf-8"), legacy)
            validate(legacy)
            f.sql("CREATE UNIQUE INDEX uk_coupon_user_template ON user_coupon(status,template_id)", legacy)
            f.sql(schema.render(adopt=True), legacy, reject="delta_guard_index_shape", stage="do not drop repurposed index")
            assert_equal(f.sql("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() "
                               "AND table_name='user_coupon' AND index_name='uk_coupon_user_template'", legacy), "2")
            print("PASS: exact fresh inventory, SELECT-only JDBC validator, repeat/repair, missing/wrong objects, "
                  "protected receipts, reviewed legacy adoption and original coupon path", flush=True)


def assert_equal(value, expected):
    if value != expected:
        raise AssertionError("fixture invariant failed")


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--connector", type=Path, required=True, help="already cached mysql-connector-j JAR")
    p.add_argument("--image", default=IMAGE, help=f"cached official mysql:8.4.<patch> only (CI default {IMAGE}); never pulled")
    args = p.parse_args()
    if not args.connector.is_file():
        p.error("connector not found (no downloads are performed)")
    verify(args.connector.resolve(), args.image)
