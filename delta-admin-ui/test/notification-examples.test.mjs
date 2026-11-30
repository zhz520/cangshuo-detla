import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {
  NOTIFICATION_EVENTS,
  NOTIFICATION_ROLES,
  NOTIFICATION_SAMPLES,
  NOTIFICATION_SOURCES,
  notificationConfigExample,
  notificationConfigGuide
} from '../src/utils/notification-examples.js'

const roles = ['user','player','admin','cs']
const events = ['new_order','order_status','refund_status','complaint_status','staff_review']
const wechatSources = new Set(NOTIFICATION_SOURCES.map(item => item.source))
const smsSources = wechatSources

test('every WeChat role has an example for every notification event', () => {
  for (const role of roles) {
    const parsed = JSON.parse(notificationConfigExample(`wechat.official.templates.${role}`))
    const applicable = role === 'user' ? events.slice(0,4) : events
    assert.deepEqual(Object.keys(parsed), applicable)
    for (const event of applicable) {
      assert.match(parsed[event].templateId, /请替换/)
      assert.ok(Object.keys(parsed[event].fields).length >= 2)
      for (const source of Object.values(parsed[event].fields)) assert.ok(wechatSources.has(source))
    }
    if (role !== 'user') assert.deepEqual(parsed.staff_review.fields, {thing1:'status',time2:'time'})
  }
})

test('every SMS role has an example for every notification event', () => {
  for (const role of roles) {
    const parsed = JSON.parse(notificationConfigExample(`sms.notification.templates.${role}`))
    assert.deepEqual(Object.keys(parsed), events)
    for (const event of events) {
      assert.match(parsed[event].templateCode, /请替换/)
      assert.ok(Object.keys(parsed[event].fields).length >= 2)
      for (const source of Object.values(parsed[event].fields)) assert.ok(smsSources.has(source))
    }
    assert.deepEqual(parsed.staff_review.fields, {message:'message',status:'status',time:'time'})
  }
})

test('unrelated configuration fields do not receive notification examples', () => {
  assert.equal(notificationConfigExample('sms.aliyun.enabled'), '')
  assert.equal(notificationConfigExample('wechat.official.app_id'), '')
  assert.equal(notificationConfigGuide('sms.aliyun.enabled'), null)
})

test('each role guide explains fields, provider setup and all five event previews', () => {
  for (const channel of ['wechat', 'sms']) {
    for (const role of NOTIFICATION_ROLES) {
      const guide = notificationConfigGuide(`${channel === 'wechat' ? 'wechat.official.templates' : 'sms.notification.templates'}.${role}`)
      assert.equal(guide.channel, channel)
      assert.equal(guide.roleLabel, ({user:'客户',player:'打手',admin:'管理员',cs:'客服'})[role])
      assert.equal(guide.sources.length, NOTIFICATION_SOURCES.length)
      assert.deepEqual(guide.sourceGroups.map(group => group.label), ['通知与事件','客户信息','订单信息','打手信息','退款信息','投诉信息','提现信息','接收人信息'])
      assert.ok(guide.sourceGroups.reduce((sum, group) => sum + group.sources.length, 0) === guide.sources.length)
      assert.deepEqual(guide.events.map(item => item.key), channel === 'wechat' && role === 'user' ? events.slice(0,4) : NOTIFICATION_EVENTS)
      assert.ok(guide.providerSteps.length >= 6)
      assert.match(guide.linkHelp, channel === 'wechat' ? /url/ : /变量名/)
      if (channel === 'wechat') {
        assert.equal(guide.officialDocs.length, 2)
        assert.ok(guide.wechatFieldTypes.some(item => item.prefix === 'thing' && item.max === 20))
        assert.ok(guide.providerSteps.some(step => step.includes('认证服务号')))
      }
      for (const event of guide.events) {
        assert.ok(event.trigger.length > 10)
        assert.equal(event.finalExample, NOTIFICATION_SAMPLES[role][event.key])
        assert.ok(event.finalExample.length > 15)
        assert.match(event.content, channel === 'wechat' ? /\{\{.+?\.DATA\}\}/ : /\$\{[A-Za-z]+\}/)
      }
    }
  }
})

test('public-account examples use current typed fields instead of legacy phrase fields', () => {
  for (const role of NOTIFICATION_ROLES) {
    const example = JSON.parse(notificationConfigExample(`wechat.official.templates.${role}`))
    for (const event of Object.values(example)) {
      assert.ok(Object.keys(event.fields).every(field => !field.startsWith('phrase')))
    }
  }
})

test('business data catalog exposes order, customer, player and aftersales fields requested by administrators', () => {
  const keys = new Set(NOTIFICATION_SOURCES.map(item => item.source))
  for (const key of [
    'customerPhone','orderAmount','productName','grabTime','playerPhone','customerType',
    'refundNo','refundAmount','refundStatus','complaintContent','complaintResult',
    'withdrawAmount','withdrawAccountName','recipientPhone'
  ]) assert.ok(keys.has(key), `missing ${key}`)
  assert.equal(new Set(NOTIFICATION_SOURCES.map(item => item.source)).size, NOTIFICATION_SOURCES.length)
  for (const source of NOTIFICATION_SOURCES) {
    assert.ok(source.label && source.example && source.note && source.category)
  }
})

test('the configuration guide lists every notification role and event family', () => {
  const document = readFileSync(new URL('../../docs/CONFIGURATION.md', import.meta.url), 'utf8')
  for (const label of ['客户', '打手', '管理员', '客服']) assert.ok(document.includes(label), `missing role ${label}`)
  for (const label of ['新订单', '订单状态', '退款状态', '投诉状态', '员工审核']) assert.ok(document.includes(label), `missing event ${label}`)
})

test('every template-content variable has a matching field mapping', () => {
  for (const channel of ['wechat', 'sms']) {
    for (const role of NOTIFICATION_ROLES) {
      const configKey = `${channel === 'wechat' ? 'wechat.official.templates' : 'sms.notification.templates'}.${role}`
      const guide = notificationConfigGuide(configKey)
      const example = JSON.parse(notificationConfigExample(configKey))
      for (const event of guide.events) {
        const pattern = channel === 'wechat' ? /\{\{([A-Za-z_]+\d*)\.DATA\}\}/g : /\$\{([A-Za-z_]+)\}/g
        const contentFields = [...event.content.matchAll(pattern)].map(match => match[1]).sort()
        const mappedFields = Object.keys(example[event.key].fields).sort()
        assert.deepEqual(mappedFields, contentFields, `${role}/${event.key}/${channel}`)
      }
    }
  }
})

test('notification settings use direct event forms and keep JSON automatic', () => {
  const config = readFileSync(new URL('../src/components/SystemConfigField.vue', import.meta.url), 'utf8')
  const editor = readFileSync(new URL('../src/components/NotificationTemplateEditor.vue', import.meta.url), 'utf8')
  assert.match(config, /<NotificationTemplateEditor v-if="template" compact/)
  assert.doesNotMatch(editor, /查看自动生成的 JSON|复制 JSON/)
  assert.match(editor, /使用推荐字段/)
  assert.match(editor, /消息点击链接/)
  assert.match(editor, /小程序 AppID/)
  assert.match(editor, /当前微信官方支持的字段类型/)
  assert.match(editor, /filterable/)
  assert.match(editor, /el-option-group/)
  assert.match(editor, /sourceHint/)
  assert.match(editor, /emit\('validity'/)
})
