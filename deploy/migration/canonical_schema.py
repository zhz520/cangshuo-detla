"""Offline MySQL schema plan. No database, network, shell, or migration executor.

check verifies the shipped inventory and frozen historical routes. inventory prints
the expected inventory. render emits SQL for a mysql batch (never use --force).
install accepts an empty catalog or this baseline's receipt; adopt is an explicit
maintenance operation AFTER a verified backup and review of history.json.
The fresh-install dump is not an upgrade script. Never replay both legacy trees.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[2]
DIR = "deploy/migration/mysql/"
STEPS = ("V001__baseline.sql", "V002__additions.sql", "V003__defaults.sql", "V004__obsolete_keys.sql",
         "V005__ops_team.sql", "V006__ops_chat.sql", "V007__ops_staff_session.sql",
         "V008__legacy_119_alignment.sql", "V009__order_operations.sql",
         "V010__vip_home_seckill.sql", "V011__review_public_anonymous.sql", "V012__product_card_media.sql",
         "V013__public_user_home.sql", "V014__category_radius_manual_membership.sql",
         "V015__grab_risk.sql", "V016__product_rules_lucky_wheel.sql",
         "V017__media_asset.sql", "V018__read_indexes_and_comments.sql",
         "V019__product_addons_and_order_batches.sql",
         "V020__wechat_login_decouple_and_legal.sql")
REVIEW_FLAG_MARKER = "-- V011: normalize an existing review flag, preserving established 0 and 1"
REVIEW_FLAG_SHA256 = "5f5c1c45c0436dc3eaa4bbb8f7502c98c9ca4c17d2a62213a964426a71017df1"
LEGAL_DEFAULTS_MARKER = "-- V010: reviewed default legal documents"
# The V010 data-only suffix is reviewed and pinned independently of the generated registry.
LEGAL_DEFAULTS_SHA256 = "8458e859ad376bcc312b0a74cb056120c32ddafbc78ee01f7f25d278cbe2c9c2"
V020_DECOUPLE_MARKER = "-- V020: reviewed index swap, login/notice backfill, and complete legal documents"
V020_DECOUPLE_SHA256 = "751c331937707437d8dad29a4b5253187142199258da510955610fe2c5e8e6f4"
CHAT_REMIND_DEFAULT = """INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'chat.sms_remind.enabled','启用聊天短信提醒','true','boolean','短信配置','控制会话内的短信提醒，不影响登录验证码及其他短信通知'
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='chat.sms_remind.enabled');"""
INVENTORY = "delta-game/delta-admin/src/main/resources/db/mysql-schema.tsv"
HISTORY = DIR + "history.json"
LEGACY_DB = "delta-game/delta-admin/src/main/resources/db/"
FORBIDDEN = {
    ("user_coupon", "uk_coupon_user_template"): "deploy/baota/migrations/20261112-coupon-multi-claim.sql",
    **{("chat_session", k): LEGACY_DB + "migration/V20261114_4__chat_session_active_unique.sql"
       for k in ("uk_id1_id2", "uk_id1_id2_active", "uk_id1_id2_status")},
}


V018_INDEXES = {
    ("order", "idx_order_hall_created"): ("status", "deleted", "player_id", "created_at"),
    ("chat_session", "idx_chat_session_peer_recent"): ("id1", "status", "last_message_at"),
    ("media_asset", "idx_media_asset_created"): ("created_at",),
}
V018_TABLE_COMMENTS = {
    "user": "客户账号与公开资料",
    "product": "商品及可售状态",
    "order": "订单主记录与履约状态",
    "payment": "支付单与渠道交易记录",
    "transaction": "客户余额流水",
    "order_settlement_ledger": "订单结算账本",
    "chat_session": "客服会话与参与者",
    "media_asset": "租户公开媒体索引",
}

V018_COLUMN_COMMENTS = {
    ("media_asset", "path"): ("VARCHAR(512) COLLATE utf8mb4_0900_bin NOT NULL",
                              "varchar(512)", "utf8mb4_0900_bin", "租户内公开文件的精确访问路径"),
    ("media_asset", "size_bytes"): ("BIGINT NOT NULL", "bigint", None, "原始媒体文件字节数"),
}


def v018_ddl():
    """Reviewable additive DDL only; skip definitions already present."""
    sql = ["-- V018: online read indexes and table comments. No business data writes.", "SET NAMES utf8mb4;"]
    for (table, name), cols in V018_INDEXES.items():
        columns = ",".join(chr(96) + c + chr(96) for c in cols)
        sql.extend([
            "SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics "
            f"WHERE table_schema=DATABASE() AND table_name='{table}' AND index_name='{name}'), 'DO 0',",
            f"  'ALTER TABLE `{table}` ADD INDEX `{name}` ({columns}), ALGORITHM=INPLACE, LOCK=NONE');",
            "PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;",
        ])
    for table, comment in V018_TABLE_COMMENTS.items():
        sql.extend([
            "SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.tables "
            f"WHERE table_schema=DATABASE() AND table_name='{table}' AND BINARY table_comment=BINARY '{comment}'), 'DO 0',",
            f"  'ALTER TABLE `{table}` COMMENT=''{comment}'', ALGORITHM=INPLACE, LOCK=NONE');",
            "PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;",
        ])
    for (table, name), (definition, _, _, comment) in V018_COLUMN_COMMENTS.items():
        sql.extend([
            "SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns "
            f"WHERE table_schema=DATABASE() AND table_name='{table}' AND column_name='{name}' "
            f"AND BINARY column_comment=BINARY '{comment}'), 'DO 0',",
            f"  'ALTER TABLE `{table}` MODIFY COLUMN `{name}` {definition} COMMENT ''{comment}'', ALGORITHM=INPLACE, LOCK=NONE');",
            "PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;",
        ])
    return "\n".join(sql) + "\n"


def v018_index_matches(table, name, columns):
    return ("(SELECT GROUP_CONCAT(IF(non_unique=1 AND sub_part IS NULL AND collation='A' AND is_visible='YES',"
            "column_name,'~') ORDER BY seq_in_index SEPARATOR ',') FROM information_schema.statistics "
            f"WHERE table_schema=DATABASE() AND table_name='{table}' AND index_name='{name}')='{','.join(columns)}'")


def digest(path):
    # Canonical content identity is independent of Git checkout line endings.
    return hashlib.sha256(path.read_bytes().replace(b"\r\n", b"\n")).hexdigest()


def archive_paths(root):
    result = [root / "delta_game.sql", root / "delta_game_recharge_migration.sql"]
    for folder in ("deploy/baota/migrations", LEGACY_DB, LEGACY_DB + "migration"):
        result.extend(sorted((root / folder).glob("*.sql")))
    return result


def plan(root=ROOT):
    found = {p.name for p in (root / DIR).glob("*.sql")}
    if found != set(STEPS):
        raise ValueError("unregistered or missing canonical SQL: " + str(sorted(found ^ set(STEPS))))
    return [{"id": "mysql/" + n.split("__")[0], "file": DIR + n, "sha256": digest(root / DIR / n)}
            for n in STEPS]


def check_history(root=ROOT):
    archive = json.loads((root / HISTORY).read_text("utf-8"))
    if archive["canonicalOrder"] != list(STEPS):
        raise ValueError("canonical order differs from historical disposition")
    rows = archive["artifacts"]
    paths = {p.relative_to(root).as_posix(): digest(p) for p in archive_paths(root)}
    if (len(rows) != len(paths) or {r["file"]: r["sha256LF"] for r in rows} != paths
            or any(not r["adoption"] or not set(r["successors"]) <= set(STEPS) for r in rows)):
        raise ValueError("historical migration missing, changed or unaccounted for: review " + HISTORY)
    return rows


def legacy_alignment(root=ROOT):
    """Render the three reviewed V001 repairs verbatim; reject additional DDL and DML."""
    baseline = (root / DIR / STEPS[0]).read_text("utf-8")
    sql = ["-- Add only missing V001 objects. Never print or deduplicate admin phones.",
           "SET NAMES utf8mb4;",
           "CREATE TEMPORARY TABLE IF NOT EXISTS delta_guard_admin_phone (ok TINYINT PRIMARY KEY);",
           "INSERT IGNORE INTO delta_guard_admin_phone VALUES(0);",
           "INSERT INTO delta_guard_admin_phone SELECT 0 WHERE NOT EXISTS "
           "(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() "
           "AND table_name='admin' AND column_name='phone_unique') AND EXISTS "
           "(SELECT 1 FROM admin WHERE phone COLLATE utf8mb4_general_ci <> '' "
           "GROUP BY phone COLLATE utf8mb4_general_ci HAVING COUNT(*)>1);"]
    for table, name, col in (("admin", "phone_unique", True),
                             ("invite_relation", "idx_invite_relation_inviter", False),
                             ("invite_reward_debt", "idx_invite_reward_debt_inviter", False)):
        lines = baseline.split(f"CREATE TABLE IF NOT EXISTS `{table}` (\n")[1].split("\n) ENGINE=", 1)[0].splitlines()
        prefix = ("" if col else "KEY ") + f"`{name}` "
        definition, = [line.strip().removesuffix(",") for line in lines if line.strip().startswith(prefix)]
        clause = ("COLUMN " if col else "") + definition.replace("'", "''")
        source, key = ("columns", "column_name") if col else ("statistics", "index_name")
        sql += [f"SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.{source} "
                f"WHERE table_schema=DATABASE() AND table_name='{table}' AND {key}='{name}'), 'DO 0',",
                f"  'ALTER TABLE `{table}` ADD {clause}');",
                "PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;"]
    return "\n".join(sql) + "\n"


def contract(root=ROOT):
    """Read the deliberately small DDL grammar. Reject unknown definitions instead of losing objects."""
    objects = {}
    primary = set()

    def put(kind, table, name, signature, file):
        key = (kind, table, name)
        if key in objects:
            raise ValueError(f"duplicate declaration: {key}")
        objects[key] = [signature, file]

    def member(table, line, file):
        if m := re.fullmatch(r"[\x60](\w+)[\x60]\s+(.+)", line):
            name, definition = m.groups()
            coltype = re.match(r"\w+(?:\([\d,]+\))?(?: unsigned)?", definition, re.I)[0].lower()
            if coltype in ("bool", "boolean", "tinyint(1)"):
                coltype = "tinyint"
            attrs = definition.upper()
            extra = ("auto" if "AUTO_INCREMENT" in attrs else
                     "stored" if "GENERATED ALWAYS" in attrs and " STORED" in attrs else
                     "virtual" if "GENERATED ALWAYS" in attrs else "-")
            nullable = "no" if "NOT NULL" in attrs else "yes"
            put("C", table, name, f"{coltype}|{nullable}|{extra}", file)
        else:
            m = re.fullmatch(r"(PRIMARY KEY|UNIQUE KEY [\x60]\w+[\x60]|KEY [\x60]\w+[\x60]) \((.+)\)", line)
            if not m:
                raise ValueError(f"unsupported definition in {file}: {table} {line}")
            prefix, columns = m.groups()
            names = [x.strip().strip(chr(96)) for x in columns.split(",")]
            if any(not re.fullmatch(r"\w+", c) for c in names):
                raise ValueError("unsupported index part: " + line)
            if prefix == "PRIMARY KEY":
                primary.update((table, c) for c in names)
            put("I", table, "PRIMARY" if prefix == "PRIMARY KEY" else prefix.split()[-1].strip(chr(96)),
                ("key" if prefix.startswith("KEY ") else "unique") + "|" + ",".join(names), file)

    for step in plan(root):
        file = step["file"]
        sql = (root / file).read_text("utf-8")
        if file.endswith("V008__legacy_119_alignment.sql"):
            if sql != legacy_alignment(root):
                raise ValueError("unreviewed legacy alignment: " + file)
            continue  # All three objects are already declared by V001.
        if file.endswith("V018__read_indexes_and_comments.sql"):
            if sql != v018_ddl():
                raise ValueError("unreviewed V018 statement: " + file)
            for (table, name), cols in V018_INDEXES.items():
                if any(("C", table, col) not in objects for col in cols):
                    raise ValueError("unknown V018 index column: " + table)
                put("I", table, name, "key|" + ",".join(cols), file)
            for table, comment in V018_TABLE_COMMENTS.items():
                if ("T", table, "-") not in objects:
                    raise ValueError("unknown V018 comment table: " + table)
                put("H", table, "-", comment, file)
            for (table, name), (_, coltype, collation, comment) in V018_COLUMN_COMMENTS.items():
                if objects[("C", table, name)][0] != coltype + "|no|-":
                    raise ValueError("V018 comment must preserve existing column type: " + table + "." + name)
                put("J", table, name, comment, file)
                if collation:
                    put("K", table, name, collation, file)
            continue
        if file.endswith("V010__vip_home_seckill.sql"):
            sql, sep, defaults = sql.partition("\n" + LEGAL_DEFAULTS_MARKER + "\n")
            if not sep or hashlib.sha256(defaults.strip().encode("utf-8")).hexdigest() != LEGAL_DEFAULTS_SHA256:
                raise ValueError("unreviewed legal content backfill: " + file)
        if file.endswith("V011__review_public_anonymous.sql"):
            sql, sep, normalize = sql.partition("\n" + REVIEW_FLAG_MARKER + "\n")
            if not sep or hashlib.sha256(normalize.strip().encode("utf-8")).hexdigest() != REVIEW_FLAG_SHA256:
                raise ValueError("unreviewed existing review flag normalization: " + file)
        if file.endswith("V020__wechat_login_decouple_and_legal.sql"):
            sql, sep, v020_suffix = sql.partition("\n" + V020_DECOUPLE_MARKER + "\n")
            if not sep or hashlib.sha256(v020_suffix.strip().encode("utf-8")).hexdigest() != V020_DECOUPLE_SHA256:
                raise ValueError("unreviewed V020 decouple/legal backfill: " + file)
            objects.pop(("I", "wechat_notice_recipient", "app_id"), None)
        body = re.sub(r"(?m)^--[^\n]*\n|^SET NAMES utf8mb4;\s*", "", sql).strip()
        if file.endswith("V009__order_operations.sql"):
            if not body.endswith(CHAT_REMIND_DEFAULT):
                raise ValueError("unreviewed SMS reminder default: " + file)
            body = body.removesuffix(CHAT_REMIND_DEFAULT).strip()
        if file.endswith((STEPS[2], "V005__ops_team.sql")):
            # Data defaults are separate from structure; only explicitly guarded inserts.
            if any(not re.fullmatch(r"INSERT INTO (?:[\x60]?sys_config[\x60]?|player_level|staff_role)\s*\(.*?"
                                    r"\)\s*SELECT\s+.+?\bWHERE (?:p\.level IS NOT NULL AND )?NOT EXISTS\s*\(.+\)", s.strip(), re.I | re.S)
                   for s in body.split(";") if s.strip()):
                raise ValueError("unreviewed defaults statement: " + file)
            continue
        if file.endswith(STEPS[3]):
            removed = re.findall(r"'ALTER TABLE [\x60](\w+)[\x60] DROP INDEX [\x60](\w+)[\x60]'", body)
            if sorted(removed) != sorted(FORBIDDEN):
                raise ValueError("unreviewed index removals: " + file)
            continue
        while body:
            if file.endswith("V006__ops_chat.sql") and body.startswith("INSERT IGNORE INTO chat_session_order "):
                # Only the reviewed, ownership-checked reconstruction can follow the DDL.
                # Do not accept arbitrary DML merely because the target table is known.
                checked_link = (
                    "INSERT IGNORE INTO chat_session_order (session_id,order_id) SELECT DISTINCT s.id,o.id "
                    "FROM chat_session s JOIN chat_message m ON m.session_id=s.id AND m.type='ORDER' "
                    "JOIN `order` o ON s.id1=1000000000+o.user_id "
                    "AND CAST(o.id AS CHAR)=JSON_UNQUOTE(JSON_EXTRACT(IF(JSON_VALID(m.content),m.content,'{}'),'$.id')) "
                    "WHERE s.status='ACTIVE' AND s.id2 BETWEEN 3000000001 AND 3999999999 "
                    "AND (o.cs_id IS NULL OR s.id2=3000000000+o.cs_id);")
                if " ".join(body.split()) != checked_link:
                    raise ValueError("unreviewed chat order association backfill: " + file)
                break
            if body.startswith("INSERT INTO wechat_official_binding_conflict_backup("):
                end = body.index("HAVING COUNT(*)>1);", body.index("INSERT INTO delta_guard_binding_conflicts SELECT"))
                body = body[end + len("HAVING COUNT(*)>1);"):].strip()
                continue
            table = re.match(r"CREATE TABLE IF NOT EXISTS [\x60](\w+)[\x60] \(\n(.+?)\n\) ENGINE=InnoDB "
                             r"DEFAULT CHARSET=utf8mb4 COLLATE=(utf8mb4_general_ci|utf8mb4_0900_ai_ci);", body, re.S)
            if table:
                put("T", table[1], "-", "innodb|" + table[3], file)
                for line in table[2].split(",\n"):
                    member(table[1], line.strip(), file)
                body = body[table.end():].strip()
                continue
            addition = re.match(r"SET @delta_ddl = IF\(EXISTS \(SELECT 1 FROM information_schema\.(columns|statistics) "
                                r"WHERE table_schema=DATABASE\(\) AND table_name='(\w+)' AND (column_name|index_name)='(\w+)'\), 'DO 0',\n"
                                r"  'ALTER TABLE [\x60](\w+)[\x60] ADD (.+?)'\);\nPREPARE delta_step FROM @delta_ddl; "
                                r"EXECUTE delta_step; DEALLOCATE PREPARE delta_step;", body)
            if not addition:
                raise ValueError("unsupported canonical statement: " + file)
            metadata, table, label, name, target, clause = addition.groups()
            col = clause.startswith("COLUMN ")
            if (target != table or (metadata, label) != (("columns", "column_name") if col else ("statistics", "index_name"))
                    or ("T", table, "-") not in objects):
                raise ValueError("guard/DDL mismatch: " + table + "." + name)
            member(table, clause.removeprefix("COLUMN ").replace("''", "'"), file)
            if list(objects)[-1] != ("C" if col else "I", table, name):
                raise ValueError("guard/object mismatch: " + table + "." + name)
            body = body[addition.end():].strip()
    for table, name in primary:
        key = ("C", table, name)
        objects[key][0] = objects[key][0].replace("|yes|", "|no|")
    for table, name in FORBIDDEN:
        put("F", table, name, "absent", DIR + STEPS[3])
    for step in plan(root):
        put("R", "schema_migrations", step["id"], step["sha256"], step["file"])
    return "".join("\t".join((*key, *objects[key])) + "\n" for key in sorted(objects))


def check(root=ROOT):
    check_history(root)
    if (root / INVENTORY).read_text("utf-8") != contract(root):
        raise ValueError("stale schema contract: " + INVENTORY)


def render(root=ROOT, *, adopt=False, fresh_catalog="", latest_only=False, step_id=None):
    check(root)
    if (latest_only or step_id) and (adopt or fresh_catalog):
        raise ValueError("incremental upgrade cannot adopt or seed")
    if fresh_catalog and adopt:
        raise ValueError("catalog seeds are fresh-install only")
    steps = plan(root)
    # Batch SQL, no database selection and no permanent scratch objects. Fail closed BEFORE DDL.
    # A false predicate deliberately collides with a private sentinel. No stored routine privileges,
    # SQL-mode-dependent division by zero, or destructive "reset" on a failed precondition.
    def guard(label, condition):
        name = "delta_guard_" + label
        return (f"CREATE TEMPORARY TABLE IF NOT EXISTS {name} (ok TINYINT NOT NULL PRIMARY KEY);\n"
                f"INSERT IGNORE INTO {name} VALUES(0);\n"
                f"INSERT INTO {name} SELECT 0 WHERE COALESCE(({condition}),0)=0;\n")
    sql = [guard("select_database", "DATABASE() IS NOT NULL"),
           "SET @delta_lock=SHA2(CONCAT('delta-schema/',DATABASE()),256);",
           guard("migration_in_progress", "GET_LOCK(@delta_lock,0)=1"),
           "SET @delta_known=0, @delta_bad=0;"]
    valid = " OR ".join(f"(id='{s['id']}' AND checksum='{s['sha256']}' AND source='CANONICAL')" for s in steps)
    # Don't conflate historical STARTUP receipts with applying canonical deltas.
    lookup = (f"SELECT COUNT(CASE WHEN id='{steps[0]['id']}' THEN 1 END), "
              f"COUNT(CASE WHEN NOT ({valid}) THEN 1 END) INTO @delta_known,@delta_bad "
              "FROM schema_migrations WHERE id LIKE 'mysql/%'").replace("'", "''")
    sql += ["SET @delta_check=IF(EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() "
            f"AND table_name='schema_migrations'),'{lookup}','DO 0');",
            "PREPARE delta_check FROM @delta_check; EXECUTE delta_check; DEALLOCATE PREPARE delta_check;",
            guard("receipts", "@delta_bad=0")]
    condition = ("(SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND "
                 "table_name IN ('admin','order','payment','sys_config'))=4" if adopt else
                 "@delta_known=1 OR NOT EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE())")
    sql.append(guard("review_legacy" if not adopt else "adoption_scope", condition))
    if not adopt:
        # Inspect once, under the migration lock and before creating any persistent table.
        # An empty level dictionary in an installed tenant is configuration, not a seed request.
        sql.append("SET @delta_empty_on_entry=NOT EXISTS(SELECT 1 FROM information_schema.tables "
                   "WHERE table_schema=DATABASE());")
    if adopt:
        # These released upgrades ALSO transform business data. Do not mask a missing prerequisite
        # by adding a default-valued column or by issuing a canonical receipt.
        for label, columns in (("limit_backfill_v20260407", ["per_user_limit_type"]),
                               ("detail_backfill_20261125", ["service_content", "detail"])):
            names = ",".join("'" + name + "'" for name in columns)
            sql.append(guard(label, "(SELECT COUNT(*) FROM information_schema.columns WHERE "
                                   "table_schema=DATABASE() AND table_name='product' AND column_name IN ("
                                   + names + f"))={len(columns)}"))
    if fresh_catalog:
        sql.append(guard("empty_catalog", "NOT EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE())"))
    if latest_only or step_id is not None:
        # Select a registered independent upgrade, never a path or a historical installer.
        if step_id is not None and (latest_only or step_id not in {s["id"] for s in steps[7:]}):
            raise ValueError("expected one registered incremental step (V008 or later)")
        index = next(i for i, s in enumerate(steps) if s["id"] == step_id) if step_id else len(steps) - 1
        sql.append(guard("complete_predecessors", "(SELECT COUNT(*) FROM schema_migrations "
                         "WHERE source='CANONICAL' AND id IN (" + ",".join(repr(s["id"]) for s in steps[:index])
                         + f"))={index}"))
        if steps[index+1:]:
            sql.append(guard("no_successors", "NOT EXISTS(SELECT 1 FROM schema_migrations WHERE id IN ("
                             + ",".join(repr(s["id"]) for s in steps[index+1:]) + "))"))
        steps = steps[index:index+1]
    for step in steps:
        if fresh_catalog and step["file"].endswith(STEPS[2]):
            sql.append(fresh_catalog)
        if not adopt and step["file"].endswith(STEPS[2]):
            sql.append("SET NAMES utf8mb4;\n"
                       "INSERT INTO player_level(id,name,sort_order,status) "
                       "SELECT s.id,s.name,s.ord,1 FROM (SELECT 1 id,'高级打手' name,30 ord "
                       "UNION ALL SELECT 2,'金牌打手',10 UNION ALL SELECT 3,'魔王护',20) s "
                       "WHERE @delta_empty_on_entry=1;")
        if step["id"] == "mysql/V018":
            sql.append(guard("v018_media_path_collation",
                             "EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() "
                             "AND table_name='media_asset' AND column_name='path' "
                             "AND collation_name='utf8mb4_0900_bin')"))
            # MODIFY repeats the full published column definition only to add a comment.
            # Never normalize a tenant whose type, default, flags or collation has drifted.
            for (table, name), (_, coltype, collation, _) in V018_COLUMN_COMMENTS.items():
                charset_guard = ("character_set_name='utf8mb4' AND collation_name='" + collation + "'"
                                 if collation else "character_set_name IS NULL AND collation_name IS NULL")
                sql.append(guard("v018_" + name + "_definition",
                                 "EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() "
                                 f"AND table_name='{table}' AND column_name='{name}' AND column_type='{coltype}' "
                                 "AND is_nullable='NO' AND column_default IS NULL AND extra='' "
                                 "AND generation_expression='' AND " + charset_guard + ")"))
            # Before any DDL, refuse a same-named index with a different definition.
            for (table, name), cols in V018_INDEXES.items():
                sql.append(guard(name, "NOT EXISTS(SELECT 1 FROM information_schema.statistics "
                                 f"WHERE table_schema=DATABASE() AND table_name='{table}' AND index_name='{name}') OR "
                                 + v018_index_matches(table, name, cols)))
        sql.append((root / step["file"]).read_text("utf-8"))
        if step["id"] == "mysql/V018":
            sql.append(guard("v018_index_shapes", " AND ".join(
                v018_index_matches(table, name, cols) for (table, name), cols in V018_INDEXES.items())))

        if step["id"] == "mysql/V017":
            # CREATE IF NOT EXISTS must not receipt a pre-existing case-insensitive table.
            # The shipped TSV covers types and indexes, but not per-column collations.
            sql.append(guard("media_asset_path_collation",
                             "EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() "
                             "AND table_name='media_asset' AND column_name='path' "
                             "AND collation_name='utf8mb4_0900_bin')"))
        sql.append("INSERT INTO schema_migrations(id,checksum,source) "
                   f"SELECT '{step['id']}','{step['sha256']}','CANONICAL' "
                   f"WHERE NOT EXISTS(SELECT 1 FROM schema_migrations WHERE id='{step['id']}');")
    if not adopt and not latest_only and step_id is None:
        from sys_config_standard import render_apply
        sql.append(render_apply(fresh_only=True))
    return "\n".join([*sql, "DO RELEASE_LOCK(@delta_lock);"]) + "\n"


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("action", choices=["check", "plan", "inventory", "render"])
    p.add_argument("--reviewed-legacy-adoption", action="store_true",
                   help="emit an existing-install batch only AFTER reviewing backups and every applicable history.json route")
    p.add_argument("--latest-only", action="store_true", help="apply only the last step, requiring all predecessor receipts")
    p.add_argument("--step", choices=["mysql/" + s.split("__")[0] for s in STEPS[7:]],
                   help="render one registered incremental step; require its exact predecessor receipts")
    a = p.parse_args(argv)
    if a.step and (a.action != "render" or a.reviewed_legacy_adoption or a.latest_only):
        p.error("--step requires render without other modes")
    if a.latest_only and (a.action != "render" or a.reviewed_legacy_adoption):
        p.error("--latest-only requires render without adoption")
    if a.reviewed_legacy_adoption and a.action != "render":
        p.error("adoption applies only to render")
    if a.action == "inventory":
        sys.stdout.write(contract())
    elif a.action == "render":
        sys.stdout.write(render(adopt=a.reviewed_legacy_adoption, latest_only=a.latest_only, step_id=a.step))
    else:
        check()
        print(json.dumps(plan(), indent=2) if a.action == "plan" else "canonical plan, inventory and archive OK")


if __name__ == "__main__":
    main()
