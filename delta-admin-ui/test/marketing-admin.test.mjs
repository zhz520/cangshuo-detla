import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { legacyMembershipTarget } from '../src/utils/config-redirects.js'
import { configTabs } from '../src/utils/config-sections.js'

const read = path => readFile(new URL('../' + path, import.meta.url), 'utf8')

test('marketing routes expose coupons, invite operations and membership tiers to administrators', async () => {
  const router = await read('src/router/index.js')
  const navigation = await read('src/utils/navigation.js')
  assert.match(router, /MarketingCoupons/)
  assert.match(router, /MarketingInvites/)
  assert.match(router, /MarketingMembership/)
  assert.match(navigation, /\/marketing\/coupons/)
  assert.match(navigation, /\/marketing\/invites/)
  assert.match(navigation, /\/marketing\/membership/)
})

test('coupon editor exposes per-user multi-claim and both operating switches are documented', async () => {
  const page = await read('src/views/marketing/Coupons.vue')
  assert.match(page, /perUserLimit/)
  assert.match(page, /系统管理 → 系统配置 → 营销策略/)
  assert.match(page, /发放与核销总开关/)
  assert.match(page, /最近领取与核销/)
  assert.match(page, /getCouponRecords/)
  assert.match(page, /已有用户领取/)
  assert.match(page, /termsLocked/)
})

test('invite operations surface refund reversals and outstanding debts', async () => {
  const page = await read('src/views/marketing/Invites.vue')
  assert.match(page, /待追回台账/)
  assert.match(page, /已退款冲正/)
  assert.match(page, /invite_reward|debts/)
  assert.match(page, /markInviteDebtRecovered/)
})

test('membership editor validates every tier through the dedicated admin page', async () => {
  const page = await read('src/views/marketing/MembershipLevels.vue')
  const api = await read('src/api/marketing.js')
  assert.match(page, /累计净消费门槛/)
  assert.match(page, /discountRate/)
  assert.match(page, /最低等级门槛必须为 0 元/)
  assert.match(page, /等级越高折扣不能变差/)
  assert.match(api, /\/admin\/membership/)
})

test('membership bookmark redirects within its original shell and removes only the old tab parameter', () => {
  for (const prefix of ['', '/h5']) {
    assert.deepEqual(legacyMembershipTarget({ path: prefix + '/system/config', query: { tab: 'membership', keep: 'ok' }, hash: '#section' }),
      { path: prefix + '/marketing/membership', query: { keep: 'ok' }, hash: '#section', replace: true })
  }
  assert.equal(legacyMembershipTarget({ path: '/system/config', query: { tab: 'email' } }), null)
  assert.equal(legacyMembershipTarget({ path: '/marketing/membership', query: { tab: 'membership' } }), null)
  assert.equal(configTabs.some(tab => tab.id === 'membership'), false)
})

test('both independently deployed apps provide the same eight badge shapes', async () => {
  const sprite = await read('public/static/membership-icons.svg')
  assert.equal(sprite, await read('../delta-h5/public/static/membership-icons.svg'))
  const artwork = [...sprite.matchAll(/<symbol id="(lv[1-8])"[^>]*>([\s\S]*?)<\/symbol>/g)]
  assert.deepEqual(artwork.map(match => match[1]), Array.from({length: 8}, (_, i) => 'lv' + (i + 1)))
  assert.equal(new Set(artwork.map(match => match[2])).size, 8)
  assert.equal(await read('src/components/membership/MembershipBadge.vue'),
    await read('../delta-h5/src/components/membership/MembershipBadge.vue'))
  assert.equal(await read('src/components/membership/luxuryBadgeIcons.ts'),
    await read('../delta-h5/src/components/membership/luxuryBadgeIcons.ts'))
})
