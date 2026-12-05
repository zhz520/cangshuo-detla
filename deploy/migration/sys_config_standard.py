"""Offline SQL renderer for the 1.45.1 sys_config data patch. Never opens a DB connection."""
import argparse
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CATALOG = ROOT / 'delta-game/delta-system/src/main/resources/config/sys-config-standard.json'
COLUMNS = ('config_key', 'config_name', 'config_value', 'value_type', 'config_group', 'remark')
LEGACY_RISK = "EXISTS(SELECT 1 FROM `order` WHERE commission_rate IS NULL AND COALESCE(settled,0)<>1)"
RATE_ABSENT = "NOT EXISTS(SELECT 1 FROM sys_config WHERE config_key='settlement.commission_rate' AND NULLIF(TRIM(config_value),'') IS NOT NULL)"


def literal(value):
    if not isinstance(value, str) or '\\' in value or any(ord(c) < 32 for c in value):
        raise ValueError('unsafe catalog literal')
    return "'" + value.replace("'", "''") + "'"


def standard():
    rows = [r for r in json.loads(CATALOG.read_text('utf-8')) if r['seed']]
    if len({r['key'] for r in rows}) != len(rows):
        raise ValueError('duplicate seed key')
    for r in rows:
        k, v = r['key'], r['default']
        if not r['name'] or not r['type'] or not r['group'] or not re.fullmatch(r'[a-z][a-z0-9._-]*', k):
            raise ValueError('invalid seed metadata')
        if k.startswith(('wx.pay.', 'wechat.', 'sms.gateway.', 'email.', 'risk.media.token')) or r['owner']=='secret':
            raise ValueError('private deployment setting outside migration scope')
        if k.startswith(('sms.aliyun.access_key_', 'sms.aliyun.template_code.', 'site_')) and k != 'site_font_family' and v:
            raise ValueError('nonempty private or branding placeholder')
    return rows


def source():
    lines = []
    for r in standard():
        values = [r[k] for k in ('key','name','default','type','group','remark')]
        lines.append('SELECT ' + ','.join(literal(v)+' AS '+c for v,c in zip(values,COLUMNS)))
    return '(\n' + '\nUNION ALL\n'.join(lines) + '\n) s'


def drift():
    return ' OR '.join(f'NOT (BINARY c.{col} <=> BINARY s.{col})' for col in ('config_name','value_type','config_group','remark'))


def render_audit():
    return ("-- Read-only. Only standard key names, metadata status and counts; no values, paths or credentials.\n"
            "SET TRANSACTION READ ONLY;\nSTART TRANSACTION WITH CONSISTENT SNAPSHOT;\n"
            "SELECT DATABASE() AS selected_database, (" + RATE_ABSENT + " AND " + LEGACY_RISK + ") AS blocked_rate;\n"
            "SELECT s.config_key, CASE WHEN c.id IS NULL THEN 'missing' ELSE 'metadata' END AS finding FROM "
            + source() + " LEFT JOIN sys_config c ON c.config_key=s.config_key WHERE c.id IS NULL OR "
            + drift() + " ORDER BY s.config_key;\nCOMMIT;\n")


def render_apply(database=None, *, fresh_only=False):
    expected = "DATABASE() IS NOT NULL" if database is None else "BINARY DATABASE()=BINARY "+literal(database)
    eligible = "(@delta_empty_on_entry=1)" if fresh_only else "1"
    # No persistent DDL; no assignment to an existing config_value, including blanks and NULL.
    return ("-- 1.45.1. Single dedicated connection, maintenance window, mysql batch without --force.\n"
            "SET NAMES utf8mb4;\nCREATE TEMPORARY TABLE delta_config_guard (ok TINYINT PRIMARY KEY);\n"
            "INSERT INTO delta_config_guard VALUES(1);\n"
            "SET TRANSACTION ISOLATION LEVEL SERIALIZABLE;\nSTART TRANSACTION;\n"
            "SET @cfg_safe=((" + expected + ") AND (NOT " + eligible + " OR NOT (" + RATE_ABSENT + " AND " + LEGACY_RISK + ")));\n"
            "INSERT INTO delta_config_guard SELECT 1 WHERE COALESCE(@cfg_safe,0)<>1;\n"
            "INSERT INTO sys_config(" + ','.join(COLUMNS) + ") SELECT s.config_key,s.config_name,"
            "CASE WHEN s.config_key='player.deposit_mode' AND EXISTS(SELECT 1 FROM sys_config old "
            "WHERE old.config_key='player.deposit_required' AND LOWER(old.config_value)='false') THEN 'NONE' "
            "ELSE s.config_value END,s.value_type,s.config_group,s.remark FROM " + source()
            + " LEFT JOIN sys_config c ON c.config_key=s.config_key WHERE @cfg_safe=1 AND " + eligible + " AND c.id IS NULL;\n"
            "UPDATE sys_config c JOIN " + source() + " ON c.config_key=s.config_key SET "
            + ','.join('c.'+col+'=s.'+col for col in ('config_name','value_type','config_group','remark'))
            + " WHERE @cfg_safe=1 AND " + eligible + " AND (" + drift() + ");\nCOMMIT;\nDROP TEMPORARY TABLE delta_config_guard;\n")


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['audit','apply'])
    parser.add_argument('--database', help='required exact target schema for an existing tenant')
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    if args.action=='apply' and not re.fullmatch(r'[A-Za-z0-9_]{1,64}', args.database or ''):
        parser.error('apply requires an explicit --database')
    args.output.write_bytes((render_audit() if args.action=='audit' else render_apply(args.database)).encode('utf-8'))
