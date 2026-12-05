import json
import unittest

from sys_config_standard import CATALOG, standard, render_apply, render_audit

# The 23 source-confirmed missing keys and the separately licensed player layout.
REQUIRED = {'order.auto_confirm_hours','order.pay_deadline_minutes','player.deposit_required',
    'settlement.commission_rate','site_logo','site_subtitle','theme.active_id','player.directory.layout',
    'withdraw.max_daily_count','withdraw.min_amount', *('sms.aliyun.'+k for k in (
        'access_key_id','access_key_secret','enabled','endpoint','sign_name','template_code.cs_message_reminder',
        'template_code.player_finish_order','template_code.player_order_assigned','template_code.player_teammate_invited',
        'template_code.verification')), *('sms.notification.templates.'+role for role in ('admin','cs','player','user'))}


class StandardTest(unittest.TestCase):
    def test_all_missing_are_physical_seeds_not_generic_write_permissions(self):
        rows = {r['key']:r for r in standard()}
        self.assertFalse(REQUIRED - rows.keys())
        for key, default in [('theme.active_id','default'),('player.directory.layout','grid'),
                             ('sms.aliyun.enabled','false'),('sms.aliyun.access_key_secret','')]:
            self.assertEqual((rows[key]['default'],rows[key]['owner']), (default,'special'))
        for r in rows.values():
            self.assertTrue(r['name'] and r['type'] and r['group'])
        self.assertEqual(rows['settlement.commission_rate']['default'],'0.1')
        self.assertEqual(rows['site_name']['group'],'站点配置')

    def test_plain_and_baota_render_share_empty_only_seed_and_steps_never_include_it(self):
        from canonical_schema import ROOT, render
        from fresh_catalog import public_catalog
        for sql in [render(), render(fresh_catalog=public_catalog(ROOT))]:
            self.assertEqual(sql.count(render_apply(fresh_only=True)),1)
            self.assertIn("AND (@delta_empty_on_entry=1) AND c.id IS NULL",sql)
            self.assertIn("AND (@delta_empty_on_entry=1) AND (NOT (BINARY c.config_name",sql)
        for sql in [render(adopt=True),render(latest_only=True),render(step_id='mysql/V017')]:
            self.assertNotIn("CREATE TEMPORARY TABLE delta_config_guard",sql)

    def test_audit_is_read_only_and_no_existing_value_is_assigned(self):
        self.assertNotRegex(render_audit(), r'(?im)^\s*(?:UPDATE|INSERT|DELETE|CREATE|ALTER|DROP) ')
        self.assertNotRegex(render_apply('fixture'), r'c\.config_value\s*=')
        self.assertIn('BINARY DATABASE()=BINARY',render_apply('fixture'))
        rows=json.loads(CATALOG.read_text('utf-8'))
        self.assertEqual(len(rows),len({r['key'] for r in rows}))
