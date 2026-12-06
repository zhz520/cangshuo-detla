import importlib.util
import json
from pathlib import Path
import re
import tempfile
import unittest
from unittest.mock import patch

import canonical_schema as schema
from fresh_catalog import public_catalog, tuples


class CanonicalSchemaTest(unittest.TestCase):
    def test_exact_inventory_is_packaged_and_covers_every_historical_create(self):
        schema.check()
        rows = [line.split("\t") for line in schema.contract().splitlines()]
        tables = {t for k, t, _, _, _ in rows if k == "T"}
        historic = set()
        for path in schema.archive_paths(schema.ROOT):
            historic.update(re.findall(r"(?im)^\s*CREATE TABLE\s+(?:IF NOT EXISTS\s+)?[\x60]?(\w+)",
                                       path.read_text("utf-8-sig")))
        self.assertFalse(historic - tables)
        self.assertIn(["I", "chat_session", "uk_chat_session_active_pair", "unique|id1,id2,active_pair_slot",
                       schema.DIR + schema.STEPS[1]], rows)
        self.assertIn(["C", "wechat_notice_queue", "approval_epoch_ms", "bigint|yes|-",
                       schema.DIR + schema.STEPS[1]], rows)
        self.assertEqual(sum(r[0] == "R" for r in rows), len(schema.STEPS))

    def test_all_public_paths_including_distinct_same_date_scripts_have_pinned_dispositions(self):
        rows = schema.check_history()
        self.assertEqual(len(rows), len({r["file"] for r in rows}))
        for fragment, count in [("/db/migration/", 13), ("/baota/migrations/", 33)]:
            self.assertEqual(sum(fragment in r["file"] for r in rows), count)
        variants = [r for r in rows if "coupon_multi_claim" in r["file"] or "coupon-multi-claim" in r["file"]]
        self.assertEqual(len({r["sha256LF"] for r in variants}), 2)
        self.assertTrue(all(r["adoption"] and r["successors"] for r in variants))

    def test_render_is_ordered_receipted_and_never_replays_a_dump_or_historical_data_rewrite(self):
        sql = schema.render()
        self.assertEqual(sql, schema.render())
        self.assertLess(sql.index("delta_guard_review_legacy"), sql.index("CREATE TABLE IF NOT EXISTS \x60admin\x60"))
        for step in schema.plan():
            self.assertIn(step["sha256"], sql)
        # V010 has exactly one reviewed data-only legal backfill suffix. All other steps
        # still reject standalone updates and upserts when running fresh or adopting a database.
        migration = (schema.ROOT / schema.DIR / schema.STEPS[9]).read_text("utf-8")
        data = migration.split(schema.LEGAL_DEFAULTS_MARKER, 1)[1].strip()
        self.assertEqual(sql.count(data), 1)
        review = (schema.ROOT / schema.DIR / schema.STEPS[10]).read_text("utf-8")
        normalize = review.split(schema.REVIEW_FLAG_MARKER, 1)[1].strip()
        self.assertEqual(sql.count(normalize), 1)
        # The non-versioned fresh-install tail runs only with the locked empty-on-entry flag.
        # Its assignments and replay gate are checked separately in test_sys_config_standard.
        from sys_config_standard import render_apply
        fresh_tail = render_apply(fresh_only=True)
        self.assertEqual(sql.count(fresh_tail), 1)
        other = sql.replace(data, "", 1).replace(normalize, "", 1).replace(fresh_tail, "", 1)
        v020 = (schema.ROOT / schema.DIR / schema.STEPS[19]).read_text("utf-8")
        approved = v020.split(schema.V020_DECOUPLE_MARKER, 1)[1].strip()
        self.assertEqual(other.count(approved), 1)
        self.assertEqual(re.findall(r"(?im)^UPDATE (\w+)", approved), ["content_config", "content_config"])
        self.assertNotRegex(v020, r"(?im)^\s*(?:DROP|TRUNCATE|DELETE|REPLACE|ALTER)\b")
        self.assertNotIn("config_value LIKE", approved)
        self.assertIn("legacy_phone_guard", approved)
        self.assertIn("FROM wechat_notice_recipient", approved)
        self.assertNotRegex(approved, r"(?i)(?:INTO|UPDATE) wechat_notice_recipient\b")
        other = other.replace(approved, "", 1)
        self.assertNotRegex(other, r"(?im)^\s*(?:DROP|TRUNCATE|DELETE|REPLACE|UPDATE|USE|CREATE DATABASE)\b")
        self.assertNotIn("ON DUPLICATE KEY UPDATE", other)
        self.assertNotIn("delta_guard_adoption_scope", sql)
        self.assertIn("delta_guard_adoption_scope", schema.render(adopt=True))
        with self.assertRaises(ValueError):
            schema.render(adopt=True, fresh_catalog="SELECT 1;")

    def test_incremental_batch_cannot_apply_predecessors_or_seed_catalog(self):
        sql = schema.render(step_id="mysql/V008")
        self.assertIn("delta_guard_receipts", sql)
        self.assertIn("delta_guard_complete_predecessors", sql)
        self.assertEqual(sql.count("INSERT INTO schema_migrations(id,checksum,source)"), 1)
        self.assertIn("SELECT 'mysql/V008'", sql)
        self.assertIn(schema.legacy_alignment(), sql)
        self.assertNotIn("INSERT INTO player_level", sql)
        self.assertNotIn("CREATE TABLE IF NOT EXISTS `admin`", sql)
        with self.assertRaises(ValueError):
            schema.render(latest_only=True, adopt=True)

    def test_v009_only_requires_v008_and_does_not_replay_it(self):
        sql = schema.render(step_id="mysql/V009")
        self.assertIn("SELECT 'mysql/V009'", sql)
        self.assertNotIn("SELECT 'mysql/V010'", sql)
        self.assertIn("delta_guard_complete_predecessors", sql)
        self.assertNotIn("ALTER TABLE `admin`", sql)
        self.assertEqual(sql.count("INSERT INTO schema_migrations(id,checksum,source)"), 1)
        self.assertIn("delta_guard_no_successors", schema.render(step_id="mysql/V008"))
        for args in ({"step_id": "mysql/V001"}, {"step_id": "mysql/V009", "adopt": True},
                     {"step_id": "mysql/V009", "latest_only": True}):
            with self.assertRaises(ValueError):
                schema.render(**args)

    def test_v010_isolated_upgrade_guards_all_predecessors_and_renders_one_receipt(self):
        sql = schema.render(step_id="mysql/V010")
        self.assertIn("delta_guard_complete_predecessors", sql)
        self.assertIn("'mysql/V009'))=9", sql)
        self.assertEqual(sql.count("INSERT INTO schema_migrations(id,checksum,source)"), 1)
        self.assertIn("SELECT 'mysql/V010'", sql)
        for prior in ("delta_guard_admin_phone", "ALTER TABLE `order`", "chat.sms_remind.enabled"):
            self.assertNotIn(prior, sql)
        self.assertIn("content_config", sql)

    def test_v010_canonical_contract_rejects_any_unreviewed_legal_mutation(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            folder = root / schema.DIR
            folder.mkdir(parents=True)
            for name in schema.STEPS:
                raw = (schema.ROOT / schema.DIR / name).read_bytes()
                if name == schema.STEPS[9]:
                    raw += b"\nDELETE FROM content_config;\n"
                (folder / name).write_bytes(raw)
            with self.assertRaisesRegex(ValueError, "unreviewed legal content backfill"):
                schema.contract(root)

    def test_v011_declaration_and_increment_do_not_replay_older_steps(self):
        sql = schema.render(step_id="mysql/V011")
        self.assertIn("'mysql/V010'))=10", sql)
        self.assertIn("SELECT 'mysql/V011'", sql)
        self.assertNotIn(schema.LEGAL_DEFAULTS_MARKER, sql)
        self.assertNotIn("ALTER TABLE `order`", sql)
        self.assertEqual(sql.count("INSERT INTO schema_migrations(id,checksum,source)"), 1)
        self.assertIn("ADD COLUMN `anonymous` TINYINT NOT NULL DEFAULT 0", sql)
        self.assertIn("C\treview\tanonymous\ttinyint|no|-", schema.contract())
        self.assertIn("C\treview\tdisplay_nickname\tvarchar(100)|yes|-", schema.contract())
        # Existing order reference and uniqueness still match the previous application's contract.
        self.assertIn("C\treview\torder_id\tbigint|no|-", schema.contract())
        self.assertIn("I\treview\tuk_order_id\tunique|order_id", schema.contract())

    def test_v012_is_only_the_nullable_preview_override(self):
        sql = schema.render(step_id="mysql/V012")
        self.assertIn("'mysql/V011'))=11", sql)
        self.assertIn("ADD COLUMN `card_media` VARCHAR(256) DEFAULT NULL", sql)
        self.assertIn("C\tproduct\tcard_media\tvarchar(256)|yes|-", schema.contract())
        self.assertEqual(sql.count("INSERT INTO schema_migrations(id,checksum,source)"), 1)
        self.assertNotIn(schema.REVIEW_FLAG_MARKER, sql)

    def test_v013_extends_only_the_business_user_and_review_index(self):
        sql = schema.render(step_id="mysql/V013")
        self.assertIn("'mysql/V012'))=12", sql)
        self.assertEqual(sql.count("ALTER TABLE `user` ADD COLUMN"), 3)
        self.assertNotIn("ALTER TABLE `admin`", sql)
        self.assertEqual(sql.count("INSERT INTO schema_migrations(id,checksum,source)"), 1)

    def test_v014_adds_only_category_corners_and_account_override(self):
        sql = schema.render(step_id="mysql/V014")
        self.assertIn("'mysql/V013'))=13", sql)
        self.assertEqual(sql.count("ALTER TABLE"), 3)
        self.assertIn("ADD COLUMN `icon_radius_enabled` TINYINT(1) NOT NULL DEFAULT 1", sql)
        self.assertIn("ADD COLUMN `manual_membership_level_id` BIGINT DEFAULT NULL", sql)
        self.assertNotIn("UPDATE `user`", sql)

    def test_v015_observability_only(self):
        sql = schema.render(step_id="mysql/V015")
        self.assertIn("'mysql/V014'))=14", sql)
        self.assertNotIn("ALTER TABLE", sql)
        self.assertIn("CREATE TABLE IF NOT EXISTS `grab_risk_event`", sql)
        self.assertIn("UNIQUE KEY `uk_grab_risk_open_player` (`open_player_id`)", sql)
        self.assertEqual(sql.count("INSERT INTO schema_migrations(id,checksum,source)"), 1)

    def test_v016_additive_and_replay_uses_only_approved_receipts(self):
        sql = schema.render(step_id="mysql/V016")
        self.assertIn("'mysql/V015'))=15", sql)
        self.assertIn("delta_guard_no_successors", sql)
        self.assertEqual(sql.count("INSERT INTO schema_migrations(id,checksum,source)"), 1)
        self.assertEqual(sql.count("ALTER TABLE `product` ADD COLUMN"), 11)
        self.assertIn("ALTER TABLE `order_sku_hold` ADD COLUMN `quantity` INT NOT NULL DEFAULT 1", sql)
        self.assertEqual(sql.count("CREATE TABLE IF NOT EXISTS `lucky_wheel_"), 4)
        self.assertNotRegex(sql, r"(?im)^\s*(?:UPDATE|DELETE|DROP|TRUNCATE)\s")

    def test_v017_adds_only_an_exact_path_media_asset_table_and_receipt(self):
        step = next(row for row in schema.plan() if row["id"] == "mysql/V017")
        self.assertEqual(step["id"], "mysql/V017")
        raw = (schema.ROOT / step["file"]).read_text("utf-8")
        self.assertIn("`path` VARCHAR(512) COLLATE utf8mb4_0900_bin NOT NULL", raw)
        self.assertEqual(raw.count(";"), 1)
        self.assertNotRegex(raw, r"(?im)^\s*(?:ALTER|DROP|INSERT|UPDATE|DELETE|TRUNCATE)\s")
        sql = schema.render(step_id=step["id"])
        self.assertIn("'mysql/V016'))=16", sql)
        self.assertLess(sql.index("delta_guard_complete_predecessors"), sql.index(raw))
        self.assertLess(sql.index(raw), sql.index("delta_guard_media_asset_path_collation"))
        self.assertLess(sql.index("delta_guard_media_asset_path_collation"), sql.index("INSERT INTO schema_migrations"))
        self.assertEqual(sql.count("CREATE TABLE IF NOT EXISTS `"), 1)
        self.assertEqual(sql.count("INSERT INTO schema_migrations(id,checksum,source)"), 1)
        self.assertIn(f"SELECT 'mysql/V017','{step['sha256']}','CANONICAL'", sql)
        rows = [tuple(line.split("\t")[:4]) for line in schema.contract().splitlines()
                if line.endswith(step["file"])]
        self.assertCountEqual(rows, [
            ("T", "media_asset", "-", "innodb|utf8mb4_general_ci"),
            ("I", "media_asset", "PRIMARY", "unique|id"),
            ("I", "media_asset", "uk_media_asset_path", "unique|path"),
            ("C", "media_asset", "id", "bigint|no|auto"),
            ("C", "media_asset", "path", "varchar(512)|no|-"),
            ("C", "media_asset", "name", "varchar(200)|no|-"),
            ("C", "media_asset", "size_bytes", "bigint|no|-"),
            ("C", "media_asset", "width", "int|no|-"),
            ("C", "media_asset", "height", "int|no|-"),
            ("C", "media_asset", "mime", "varchar(64)|no|-"),
            ("C", "media_asset", "pinned", "tinyint|no|-"),
            ("C", "media_asset", "created_at", "datetime|no|-"),
            ("C", "media_asset", "updated_at", "datetime|no|-"),
            ("R", "schema_migrations", step["id"], step["sha256"]),
        ])

    def test_v018_only_adds_reviewed_indexes_and_comments(self):
        step = next(s for s in schema.plan() if s["id"] == "mysql/V018")
        raw = (schema.ROOT / step["file"]).read_text("utf-8")
        self.assertEqual(raw, schema.v018_ddl())
        sql = schema.render(step_id=step["id"])
        self.assertIn("'mysql/V017'))=17", sql)
        self.assertLess(sql.index("delta_guard_idx_order_hall_created"), sql.index(raw))
        self.assertLess(sql.index(raw), sql.index("delta_guard_v018_index_shapes"))
        self.assertLess(sql.index("delta_guard_v018_index_shapes"), sql.index("INSERT INTO schema_migrations"))
        self.assertEqual(sql.count("INSERT INTO schema_migrations(id,checksum,source)"), 1)
        self.assertNotRegex(raw, r"(?im)^\s*(?:INSERT|UPDATE|DELETE|DROP|TRUNCATE)\s")

    def test_v019_only_adds_commerce_structure(self):
        step = next(step for step in schema.plan() if step["id"] == "mysql/V019")
        sql = schema.render(step_id=step["id"])
        self.assertEqual(schema.render(step_id="mysql/V020"), schema.render(latest_only=True))
        self.assertIn("'mysql/V018'))=18", sql)
        raw = (schema.ROOT / step["file"]).read_text("utf-8")
        self.assertNotRegex(raw, r"(?im)^\s*(?:INSERT|UPDATE|DELETE|DROP|TRUNCATE)\s")
        self.assertLess(sql.index(raw), sql.index("INSERT INTO schema_migrations"))
        rows = {tuple(row.split("\t")[:4]) for row in schema.contract().splitlines() if row.endswith(step["file"])}
        self.assertLessEqual({
            ("T", "product_addon", "-", "innodb|utf8mb4_general_ci"),
            ("T", "order_batch", "-", "innodb|utf8mb4_general_ci"),
            ("C", "order", "addon_info", "text|yes|-"),
            ("C", "order", "addon_amount", "decimal(10,2)|no|-"),
            ("C", "order", "preferred_time", "varchar(120)|yes|-"),
            ("C", "order", "batch_no", "varchar(64)|yes|-"),
            ("I", "order", "idx_order_batch_no", "key|batch_no"),
        }, rows)

    def test_level_seed_is_new_install_only_not_an_adoption_or_replay_default(self):
        fresh = schema.render()
        adoption = schema.render(adopt=True)
        self.assertEqual(fresh.count("INSERT INTO player_level("), 1)
        self.assertNotIn("INSERT INTO player_level(", adoption)
        self.assertNotIn("CONCAT('Lv.',p.level)", fresh + adoption)
        self.assertLess(fresh.index("SET @delta_empty_on_entry="), fresh.index("CREATE TABLE IF NOT EXISTS `admin`"))
        self.assertIn("WHERE @delta_empty_on_entry=1", fresh)

    def test_ops_upgrade_declares_the_columns_and_keys_checked_at_startup(self):
        rows = {tuple(line.split("\t")[:4]) for line in schema.contract().splitlines()}
        self.assertLessEqual({
            ("C", "chat_session", "transfer_version", "bigint|no|-"),
            ("I", "chat_session_handoff", "PRIMARY", "unique|session_id,transfer_version"),
            ("I", "chat_session_order", "PRIMARY", "unique|session_id,order_id"),
            ("I", "staff_shift_window", "PRIMARY", "unique|admin_id"),
            ("C", "admin", "auth_version", "bigint|no|-"),
        }, rows)

    def test_fresh_install_does_not_import_the_archived_single_order_limit(self):
        self.assertNotIn("'order.max_active_per_player'", public_catalog(schema.ROOT))
        self.assertIn("WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='order.max_active_per_player')",
                      schema.render())

    def test_unregistered_sql_or_changed_archive_is_not_silently_accepted(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            folder = root / schema.DIR
            folder.mkdir(parents=True)
            for n in (*schema.STEPS, "unexpected.sql"):
                (folder / n).write_text("SELECT 1;", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "unregistered"):
                schema.plan(root)
            legacy = root / "old.sql"
            legacy.write_text("SELECT 2;", encoding="utf-8")
            (root / schema.HISTORY).write_text(json.dumps({"canonicalOrder": list(schema.STEPS), "artifacts": [
                {"file": "old.sql", "sha256LF": "wrong", "adoption": "review", "successors": [schema.STEPS[0]]}
            ]}), encoding="utf-8")
            with patch.object(schema, "archive_paths", return_value=[legacy]):
                with self.assertRaisesRegex(ValueError, "missing, changed"):
                    schema.check_history(root)

    def test_public_fixture_parser_preserves_quoted_data_separators(self):
        self.assertEqual(list(tuples("(1,'a),(b'),(2,'x''y;z')")), ["(1,'a),(b')", "(2,'x''y;z')"])
        with self.assertRaises(ValueError):
            list(tuples("(1,'unfinished"))

    def test_db_helper_refuses_remote_daemon_and_unverified_container_before_writes(self):
        path = schema.ROOT / "deploy/qa/check_mysql84_schema.py"
        spec = importlib.util.spec_from_file_location("mysql84_gate", path)
        helper = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(helper)
        with patch.object(helper, "checked") as lookup:
            for image in ("mysql:latest", "mysql:8.4", "mysql:9.1.0", "example.invalid/mysql:8.4.11"):
                with self.assertRaisesRegex(ValueError, "explicit"):
                    helper.local_image_id(["docker"], image)
            lookup.assert_not_called()
            lookup.return_value = "sha256:" + "1" * 64
            self.assertEqual(helper.local_image_id(["docker"], "mysql:8.4.11"), lookup.return_value)
            lookup.assert_called_once_with(["docker", "image", "inspect", "--format", "{{.Id}}", "mysql:8.4.11"])
            lookup.return_value = "not-an-image-id"
            with self.assertRaisesRegex(RuntimeError, "identity"):
                helper.local_image_id(["docker"], "mysql:8.4.11")
        with patch.dict(helper.os.environ, {"DOCKER_HOST": "tcp://untrusted.invalid:2375"}), patch.object(helper, "run") as run:
            with self.assertRaisesRegex(RuntimeError, "local"):
                helper.docker_cli()
            run.assert_not_called()
        with self.assertRaisesRegex(RuntimeError, "unproven"):
            helper.Fixture(["docker"], "existing-container", "a"*32)
        f = helper.Fixture(["docker"], "a"*64, "b"*32)
        with patch.object(helper, "checked", return_value="wrong owner"), patch.object(helper, "run") as run:
            with self.assertRaisesRegex(RuntimeError, "ownership"):
                f.sql("SELECT 1")
            run.assert_not_called()
        with patch.object(f, "prove"), patch.object(helper, "run") as run:
            with self.assertRaisesRegex(RuntimeError, "not created"):
                f.sql("SELECT 1", "foreign")
            run.assert_not_called()


if __name__ == "__main__":
    unittest.main()
