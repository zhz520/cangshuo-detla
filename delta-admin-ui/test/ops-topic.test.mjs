import test from 'node:test'
import assert from 'node:assert/strict'
import { defaultRange, formatMetric, rangeError, pageData } from '../src/views/ops/topic-model.js'
import { buildInventory } from '../../deploy/qa/theme-route-inventory.mjs'
import { buildNavigation } from '../src/utils/navigation.js'

test('日期以北京时间为界，首尾自然日均计入查询上限', () => {
  assert.deepEqual(defaultRange(new Date('2026-11-30T16:00:00Z')), { startDate: '2026-11-25', endDate: '2026-12-01' })
  const range = (startDate, endDate) => rangeError({ startDate, endDate }, 31)
  assert.equal(range('2026-12-01', '2026-12-31'), '')
  for (const [start, end] of [['2026-12-01', '2027-01-01'], ['', ''], ['2026-02-30', '2026-03-01'], ['2026-12-03', '2026-12-02']]) assert.ok(range(start, end))
})

test('区分零、缺失、金额和比率；异常明细不冒充空结果', () => {
  assert.equal(formatMetric(null, 'money'), '—')
  assert.equal(formatMetric(0, 'percent'), '0%')
  assert.equal(formatMetric('12.40', 'money'), '¥12.40')
  assert.deepEqual(pageData([], 0), { rows: [], total: 0 })
  assert.throws(() => pageData(null, 0)); assert.throws(() => pageData([], -1))
})

test('三档快捷区间含今天，跨年和闰日不偏一天', () => {
  for (const days of [7, 30, 90]) {
    const r = defaultRange(new Date('2024-02-29T17:30:00Z'), days)
    assert.equal(r.endDate, '2024-03-01')
    assert.equal((Date.parse(r.endDate) - Date.parse(r.startDate)) / 86400000 + 1, days)
  }
})

test('领取同期群与用券订单不混用，负净让利和未知退券不转为零', async () => {
  const { topics, toReport } = await import('../src/views/ops/report-model.js')
  const data = { summary: { claimed: 5, cohortRedeemed: 1, redemptionRate: 20, redeemed: 7, netDiscount: -10 },
    total: 1, records: [{ orderNo: 'fixture', refundedInPeriod: true, paidInPeriod: false, recovered: null }],
    ranking: [{ templateId: 12, templateName: '合成券', netDiscount: -10 }] }
  const view = toReport('coupons', data)
  assert.deepEqual(topics.coupons.metrics.slice(0,4).map(m => view.summary[m.key]), [5, 1, 20, 7])
  assert.equal(view.charts[0].rows[0].netDiscount, -10)
  assert.equal(topics.coupons.columns.find(c => c.key === 'recovered').format(null), '无法判定')
  assert.equal(view.rows[0].paidInPeriod, false)
  assert.throws(() => toReport('coupons', { ...data, ranking: undefined }))
  const refunds = toReport('refunds', { summary: { refundRate: null }, ranking: [], distribution: [], records: [], total: 0 })
  assert.equal(formatMetric(refunds.summary.refundRate, 'percent'), '—')
})

test('风控原因来自概览；白名单命中不是复核状态，限时维护禁止空说明、过期或超期', async () => {
  const { riskOverview, riskPayload, canReview, canMaintain } = await import('../src/views/ops/risk-model.js')
  assert.equal(riskOverview({ byReason: [{ reason: 'VERIFY_RATE_LIMITED', count: 3 }] }).byReason[0].label, '验证频率超限')
  assert.equal(canReview({ status: 'OPEN', whitelistHit: true }), true)
  assert.equal(canReview({ status: 'CONFIRMED' }), false)
  assert.equal(canMaintain({ active: false }), false)
  const now = Date.parse('2026-12-01T04:00:00Z')
  const form = { playerId: '701', note: '  合成原因  ', expiresAt: '2026-12-31T12:00' }
  const expected = { reason: '合成原因', expiresAt: '2026-12-31T12:00:00' }
  assert.deepEqual(riskPayload('edit', form, now), expected)
  assert.deepEqual(riskPayload('add', form, now), { ...expected, playerId: '701' })
  for (const bad of [{ note: ' ' }, { expiresAt: '2026-12-31T12:01' }, { expiresAt: '2026-12-01T12:00' }, { playerId: '-1' }]) {
    assert.throws(() => riskPayload('add', { ...form, ...bad }, now))
  }
  assert.throws(() => riskPayload('review', { status: 'OPEN', note: '说明' }))
})

test('四专题均有 PC 和 H5 入口，受角色及权限过滤且只出现在经营分析组', async () => {
  const { routes } = await buildInventory()
  const paths = ['/ops-analytics/customers', '/ops-analytics/coupons', '/ops-analytics/refunds', '/grab-risk']
  const records = paths.map(path => {
    const entry = routes.admin.find(r => r.path === path)
    assert.ok(entry, path)
    const alias = routes.admin.find(r => r.path === '/h5' + path)
    assert.equal(alias?.component, entry.component)
    assert.equal(alias?.meta.permission, entry.meta.permission)
    assert.ok(entry.meta.permission)
    return { path, children: [{ path: '', meta: entry.meta }] }
  })
  const menus = (role, allow) => buildNavigation(records, role, allow).flatMap(g => g.items)
  assert.deepEqual(menus('cs', () => true), [])
  assert.deepEqual(menus('admin', () => false), [])
  const groups = menus('admin', () => true)
  assert.equal(groups.length, 1)
  assert.equal(groups[0].id, 'nav-analytics')
  assert.deepEqual(groups[0].children.map(i => i.path), paths)
})
