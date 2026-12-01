import test from 'node:test'
import assert from 'node:assert/strict'
import {configGroupCounts,editableSystemConfigs,isSystemConfigVisible,orderedConfigGroups} from '../src/utils/system-config.js'

import { configTabs, configSection, configReadiness, orderConfigFields } from '../src/utils/config-sections.js'
import { detailMediaLabel, parseDetailMedia } from '../src/utils/product-detail-media.js'

test('detail media is an editable display field with an explicit inheritance label', () => {
  const key = 'display.product_detail_media'
  assert.equal(configSection(key), 'product-media')
  assert.ok(configTabs.find(tab => tab.id === 'display').panels.some(panel => panel.id === configSection(key)))
  assert.equal(isSystemConfigVisible({ configKey: key, configGroup: '前台展示', valueType: 'detail-media' }), true)
  assert.equal(detailMediaLabel(null), '全站默认')
  assert.equal(detailMediaLabel('{"mode":"original"}'), '原图自适应')
  const custom = { mode: 'custom', ratio: '3:4', maxHeight: 192, fit: 'scale-down', align: 'bottom', radius: 14 }
  assert.deepEqual(parseDetailMedia(JSON.stringify(custom)), custom)
  assert.equal(parseDetailMedia(JSON.stringify({ ...custom, css: 'initial' })), null)
  assert.equal(parseDetailMedia(JSON.stringify({ ...custom, ratio: ['3:4'] })), null)
  assert.equal(parseDetailMedia('{"mode":"custom","height":"100vw","fit":"cover","align":"center","radius":0}'), null)
})

test('account, age and payment keep their tabs; supplier secrets stay out of the generic config editor', () => {
  const tabFor = key => configTabs.find(tab => tab.panels.some(panel => panel.id === configSection(key)))?.id
  assert.equal(tabFor('wechat.official.app_secret'),'login')
  assert.equal(tabFor('auth.age_confirmation.enabled'),'age')
  assert.equal(tabFor('wx.pay.public-key-path'),'certificate')
  assert.equal(tabFor('wx.pay.h5-enabled'),'payment')
  assert.equal(configSection('sms.aliyun.access_key_secret'),'')
  assert.equal(tabFor('sms.aliyun.cooldown_seconds'),'sms')
  assert.equal(isSystemConfigVisible({configGroup:'短信配置',configKey:'sms.aliyun.access_key_secret'}),false)
  assert.equal(configReadiness('login', {'wechat.official.app_id':'wx-fixture','wechat.official.app_secret':'********'}),'complete')
  assert.equal(configReadiness('login', {'wechat.official.app_id':'wx-fixture'}),'incomplete')
  assert.equal(configReadiness('sms', null), null)
})

const config = (configKey, configName = configKey, configGroup = '站点配置') => ({configKey,configName,configGroup})

test('system config save excludes dedicated email and business settings', () => {
  const configs = [
    config('site_name'),
    config('email.notifications.enabled'),
    config('email.notifications.password'),
    config('wallet.recharge.packages'),
    config('features.reward_grab'),
    config('player.deposit_required'),
    config('internal.helper', '')
  ]
  assert.deepEqual(editableSystemConfigs(configs).map(item => item.configKey), ['site_name'])
  assert.equal(isSystemConfigVisible(configs[1]), false)
})

test('chat reminder switch stays editable in SMS settings for either saved value', () => {
  const key = 'chat.sms_remind.enabled'
  const tab = configTabs.find(tab => tab.id === 'sms')
  assert.ok(tab.panels.some(panel => panel.id === configSection(key)))
  for (const value of ['true','false']) {
    const row = {...config(key, '启用聊天短信提醒', '短信配置'), valueType:'boolean', configValue:value}
    assert.deepEqual(editableSystemConfigs([row, config('sms.gateway.secret', '网关密钥', '短信配置')]), [row])
  }
})

test('both deposit settings remain editable together in enrollment and preserve saved amounts', () => {
  const amount = { ...config('player.deposit_amount', '入驻押金金额（元）', '打手配置'), id: 71, configValue: '68.50' }
  const mode = { ...config('player.deposit_mode', '押金政策', '打手配置'), id: 72, configValue: 'REQUIRED' }
  const panel = configTabs.find(tab => tab.id === 'enrollment').panels.find(panel => panel.id === 'deposit')
  assert.equal(panel.title, '打手押金')
  const fields = editableSystemConfigs([amount, mode, config('player.deposit_required')])
    .filter(item => configSection(item.configKey) === panel.id)
  assert.deepEqual(orderConfigFields(fields), [mode, amount])
})

test('official notification templates and toggles are unified out of generic system config while login OAuth credentials remain', () => {
  const official = config('wechat.official.enabled', '公众号通知', '公众号通知')
  const customCopy = config('wechat.notice.custom_copy', '自定义通知文案', '公众号通知')
  const legacy = config('wechat.official.template.new_order', '旧版通用模板', '公众号通知')
  const appId = config('wechat.official.app_id', '公众号 AppID', '公众号通知')
  const roles = ['user', 'player', 'admin', 'cs'].map(role =>
    config(`wechat.official.templates.${role}`, `${role}专属模板`, '公众号通知'))
  const enabled = new Set(['official_wechat_notifications'])

  assert.equal(isSystemConfigVisible(official, enabled), false)
  assert.equal(isSystemConfigVisible(customCopy, enabled), false)
  assert.equal(isSystemConfigVisible(legacy, enabled), false)
  assert.deepEqual(editableSystemConfigs([appId, official, customCopy, legacy, ...roles], enabled).map(item => item.configKey), ['wechat.official.app_id'])
})

test('system config groups keep a stable menu order and expose item counts', () => {
  const configs = [
    config('a', 'A', '公众号通知'),
    config('b', 'B', '站点配置'),
    config('c', 'C', '打手配置'),
    config('d', 'D', '自定义分组'),
    config('e', 'E', '站点配置')
  ]

  assert.deepEqual(orderedConfigGroups(configs), ['站点配置', '打手配置', '公众号通知', '自定义分组'])
  assert.equal(configGroupCounts(configs).get('站点配置'), 2)
  assert.equal(configGroupCounts(configs).get('自定义分组'), 1)
})
