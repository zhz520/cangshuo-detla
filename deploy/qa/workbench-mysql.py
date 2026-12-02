"""Emit only schema for the local WorkbenchIntegrationTest MySQL fixture."""
import re
from pathlib import Path

root = Path(__file__).resolve().parents[2]
tables = {
    "order", "order_player", "order_progress", "complaint", "withdraw",
    "order_relay_request", "player_replace_request", "player", "player_wallet",
    "payment", "chat_session", "chat_message", "system_notification", "user",
    "refund_request", "refund_request_audit",
}
dump = (root / "delta_game.sql").read_text(encoding="utf-8")
ddl = {
    match[1]: match[0] for match in re.finditer(
        r"CREATE TABLE `([^\n`]+)` \(.*?\n\) ENGINE=[^\n]*;", dump, re.S
    ) if match[1] in tables
}
if ddl.keys() != tables:
    raise SystemExit("Required test tables missing from base schema")
resource = root / "delta-game/delta-admin/src/main/resources/db"
print("SET NAMES utf8mb4; CREATE DATABASE IF NOT EXISTS workbench_qa CHARACTER SET utf8mb4; USE workbench_qa;")
for name in sorted(tables):
    print(ddl[name].replace("CREATE TABLE ", "CREATE TABLE IF NOT EXISTS ", 1))
# The base dump predates the staff-owner column added in V002. The CI fixture is reusable.
print("""SET @q = IF(EXISTS(SELECT 1 FROM information_schema.columns
 WHERE table_schema=DATABASE() AND table_name='order' AND column_name='cs_id'),
 'SELECT 1','ALTER TABLE `order` ADD COLUMN cs_id BIGINT DEFAULT NULL');
 PREPARE wb_ddl FROM @q; EXECUTE wb_ddl; DEALLOCATE PREPARE wb_ddl;""")
for name in ("governance-v1.sql", "workbench.sql"):
    print((resource / name).read_text(encoding="utf-8"))
for ddl_file in ("deploy/baota/migrations/20261118-player-deposit-refund.sql", "deploy/migration/mysql/V015__grab_risk.sql"):
    print((root / ddl_file).read_text(encoding="utf-8"))
