"""Data-only projection of the *pinned public first-install fixture*, never used during upgrades/CI DB tests."""
import re
from pathlib import Path

from canonical_schema import check_history, digest

PUBLIC = {"banner", "category", "category_form_field", "notice", "product", "quick_reply", "recommend_category", "sys_config"}
# Never copy a gateway credential, payment setting or private account from a dump.
PUBLIC_SETTINGS = {
    "settlement.commission_rate", "withdraw.min_amount", "withdraw.max_daily_count",
    # The canonical V005 migration supplies the current capacity, not the archived demo row.
    "order.auto_confirm_hours", "order.pay_deadline_minutes",
    "site_name", "site_subtitle", "site_logo", "site_admin_title", "player.deposit_required", "player.deposit_amount",
    "sms.aliyun.enabled", "sms.aliyun.cooldown_seconds", "sms.aliyun.user_player_cooldown_seconds", "sms.aliyun.player_fee",
}


def tuples(sql):
    # A comma, closing parenthesis or semicolon inside a quoted literal is not a row boundary.
    depth = start = i = 0
    quoted = False
    while i < len(sql):
        c = sql[i]
        if quoted:
            if c == "\\":
                i += 1
            elif c == "'":
                if sql[i+1:i+2] == "'":
                    i += 1
                else:
                    quoted = False
        elif c == "'":
            quoted = True
        elif c == "(":
            if not depth:
                start = i
            depth += 1
        elif c == ")":
            depth -= 1
            if not depth:
                yield sql[start:i+1]
        elif not depth and c not in ", ":
            raise ValueError("unexpected public fixture syntax")
        i += 1
    if quoted or depth:
        raise ValueError("incomplete public fixture")


def public_catalog(root: Path):
    archive = root / "delta_game.sql"
    if not any(r["file"] == "delta_game.sql" and r["sha256LF"] == digest(archive) for r in check_history(root)):
        raise ValueError("unrecognized first-install fixture")
    text = archive.read_text("utf-8")
    result = ["-- Public first-install fixture only. Never mix with tenant upgrades."]
    seen = set()
    for match in re.finditer(r"^INSERT INTO [\x60](\w+)[\x60] VALUES (.*);$", text, re.M):
        table, values = match.groups()
        if table not in PUBLIC or table in seen:
            raise ValueError("unreviewed first-install fixture table")
        seen.add(table)
        ddl = re.search(r"CREATE TABLE [\x60]" + table + r"[\x60] \((.*?)\n\) ENGINE", text, re.S)
        cols = re.findall(r"^\s*[\x60](\w+)[\x60] ", ddl[1], re.M)
        if table == "product":
            # These three nullable fields postdate the public fixture's positional INSERT.
            cols = [c for c in cols if c not in ("service_duration", "service_method", "service_notice")]
        if table == "sys_config":
            rows = []
            for row in tuples(values):
                key = re.match(r"\(\d+,'([\w.]+)',", row)
                if key and key[1] in PUBLIC_SETTINGS:
                    rows.append(row)
            values = ",".join(rows)
        result.append(f"INSERT INTO \x60{table}\x60 (" + ",".join(f"\x60{c}\x60" for c in cols) + ") VALUES " + values + ";")
    if seen != PUBLIC:
        raise ValueError("public first-install fixture incomplete")
    return "\n".join(result)
