import assert from 'node:assert/strict'
import { test } from 'node:test'
import { resourceMetrics } from '../src/views/dashboard/resource-metrics.mjs'
import { previewHike, productRuleErrors, productRuleFields } from '../src/views/product/product-rules.mjs'
import { newActivity, editActivity, wheelErrors, wheelPayload, wheelProbability } from '../src/views/marketing/wheel-rules.mjs'

test('four resource stats aggregate count and bytes without inventing missing values', () => {
  const data = { enabledModuleCount: 0, databaseTableCount: 12, databaseBytes: 1572864,
    attachmentCount: 17, attachmentBytes: 1048576, imageCount: 1, imageBytes: 10 }
  const metrics = resourceMetrics(data)
  assert.deepEqual(metrics.map(row => [row.value, row.size]), [
    ['0', ''], ['12', '1.5 MB'], ['17', '1 MB'], ['1', '< 0.01 MB']
  ])
  assert.throws(() => resourceMetrics({ ...data, databaseBytes: undefined }), /响应不完整/)
})

test('product rules default safely and preserve a disabled sales display', () => {
  const fields = productRuleFields()
  assert.deepEqual([fields.minOrderQuantity, fields.maxOrderQuantity, fields.virtualSales, fields.showSales], [1, 0, 0, true])
  assert.equal(productRuleFields({ showSales: false }).showSales, false)
  assert.deepEqual(productRuleErrors(fields), {})
  assert.deepEqual(Object.keys(productRuleErrors({ ...fields, minOrderQuantity: 3, maxOrderQuantity: 2, virtualSales: -1, luckyWheelEnabled: true })),
    ['maxOrderQuantity', 'virtualSales', 'luckyWheelId'])
  assert.ok(productRuleErrors({ ...fields, minOrderQuantity: 0 }).minOrderQuantity)
})

test('hike preview uses effective sales, integer cents, and the cap, never display sales', () => {
  const form = { ...productRuleFields(), price: 2.35, priceHikeEnabled: true, priceHikeStepSales: 3,
    priceHikeAmount: 0.23, priceHikeCap: 2.99, virtualSales: 2000 }
  assert.equal(previewHike(form, 0), '2.35')
  assert.equal(previewHike(form, 7), '2.81')
  assert.equal(previewHike(form, Number.MAX_SAFE_INTEGER), '2.99')
  assert.equal(previewHike(form, null), null)
  assert.equal(previewHike({ ...form, priceHikeCap: 1.99 }, 20), null)
})

test('wheel configuration weights have deterministic, exact percentage allocation', () => {
  const same = [1, 1, 1].map(weight => ({ weight }))
  assert.deepEqual(wheelProbability(same), [33.34, 33.33, 33.33])
  assert.deepEqual(wheelProbability([{ weight: 0 }, { weight: 1 }, { weight: 3 }]), [0, 25, 75])
})

test('wheel configuration enforces safe prize types, stock, fallback, and output fields', () => {
  const activity = newActivity()
  activity.name = '本地抽奖'
  activity.prizes[1].name = '一张券'
  activity.prizes[1].type = 'COUPON'
  assert.equal(wheelErrors(activity)['prizes-1-couponId'], '请选择优惠券')
  activity.prizes[1].couponId = '15'
  assert.deepEqual(wheelErrors(activity), {})
  const body = wheelPayload(activity)
  assert.equal(body.prizes[1].couponId, '15')
  assert.ok(!Object.hasOwn(body.prizes[1], 'remainingStock'))
  assert.equal(body.prizes[0].totalStock, 0)
  const edited = editActivity({ ...activity, prizes: [body.prizes[0], { ...body.prizes[1], totalStock: 15, remainingStock: 10 }] })
  edited.prizes[1].originalTotalStock = 15
  edited.prizes[1].totalStock = 4
  assert.ok(wheelErrors(edited)['prizes-1-totalStock'])
  edited.prizes[1].type = 'BALANCE'
  assert.ok(wheelErrors(edited)['prizes-1-type'])
})
