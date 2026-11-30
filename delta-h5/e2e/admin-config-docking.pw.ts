import { expect, type Page, type Route } from '@playwright/test'
import { fixtureApi, test } from './apiFixture'

const ok = (r: Route, data: unknown) => r.fulfill({ json: { code: 200, data } })

async function setupSiteAndUser(page: Page, overrides: {
  site?: Record<string, string>
  identity?: Record<string, unknown>
  invite?: Record<string, unknown>
}) {
  await page.addInitScript(() => {
    localStorage.setItem('delta-h5:session:' + location.host + ':user', 'user-token')
  })
  await fixtureApi(page, r => {
    const p = new URL(r.request().url()).pathname
    if (p.endsWith('/system/config/site')) {
      return ok(r, {
        order_purchase_enabled: 'true',
        order_guest_checkout_enabled: 'true',
        wx_pay_enabled: 'true',
        wx_pay_h5_enabled: 'true',
        ...(overrides.site ?? {}),
      })
    }
    if (p.endsWith('/user/profile')) return ok(r, { id: 7, nickname: '测试玩家' })
    if (p.endsWith('/user/identity/status')) return ok(r, overrides.identity ?? { available: true, status: 'NOT_SUBMITTED' })
    if (p.endsWith('/product/11')) return ok(r, { id: 11, name: '双排陪玩', categoryId: 1 })
    if (p.endsWith('/product/category/1/form-fields')) return ok(r, [])
    if (p.endsWith('/user/game-info/list/1')) return ok(r, [])
    if (p.endsWith('/app/players/categories')) return ok(r, [])
    if (p.endsWith('/product/11/skus')) return ok(r, { required: false, items: [] })
    if (p.endsWith('/order/quote')) return ok(r, { productId: 11, productName: '双排陪玩', amount: '50.00' })
    if (p.endsWith('/user/coupons/mine')) return ok(r, [{ id: 1, name: '新人立减券', status: 'AVAILABLE' }])
    if (p.endsWith('/user/coupons/available')) return ok(r, [])
    if (p.endsWith('/user/invites')) return ok(r, overrides.invite ?? { enabled: true, code: 'AB23CD45', invitedCount: 2, rewardTotal: 20, relations: [{ id: 1, status: 'REWARDED', created_at: '2026-11-20' }] })
    return ok(r, [])
  })
}

test('identity_prompt_mode REMIND 与 REQUIRED 正确控制账号提醒与下单拦截', async ({ page }) => {
  await setupSiteAndUser(page, {
    site: { identity_prompt_mode: 'REMIND' },
    identity: { available: true, status: 'NOT_SUBMITTED' },
  })
  await page.goto('/account')
  await expect(page.getByRole('link', { name: /建议完成实名认证/ })).toHaveAttribute('href', '/account/identity')
  await page.goto('/checkout/11')
  await expect(page.getByText('建议完成实名认证，保障账号与交易安全。')).toBeVisible()
  await expect(page.getByRole('button', { name: '提交订单' })).toBeEnabled()

  await setupSiteAndUser(page, {
    site: { identity_prompt_mode: 'REQUIRED' },
    identity: { available: true, status: 'NOT_SUBMITTED' },
  })
  await page.goto('/checkout/11')
  await expect(page.getByRole('heading', { name: '请先完成实名认证' })).toBeVisible()
  await expect(page.getByRole('button', { name: '提交订单' })).toHaveCount(0)

  await setupSiteAndUser(page, {
    site: { identity_prompt_mode: 'REQUIRED' },
    identity: { available: true, status: 'APPROVED' },
  })
  await page.goto('/checkout/11')
  await expect(page.getByRole('button', { name: '提交订单' })).toBeEnabled()
})

test('营销开关与协同开关在 H5 端正确隐藏或禁用对应操作', async ({ page }) => {
  await setupSiteAndUser(page, {
    site: { coupon_issue_enabled: 'false', coupon_redeem_enabled: 'false' },
    invite: { enabled: false, code: 'AB23CD45', invitedCount: 2, rewardTotal: 20, relations: [{ id: 1, status: 'REWARDED', created_at: '2026-11-20' }] },
  })
  await page.goto('/checkout/11')
  await expect(page.getByText('应付金额 ¥50.00')).toBeVisible()
  await expect(page.getByLabel('优惠券')).toHaveCount(0)

  await page.goto('/account/coupons')
  await expect(page.getByText('优惠券领取暂未开启')).toBeVisible()

  await page.goto('/account/invites')
  await expect(page.getByText('邀请奖励活动暂未开启，历史邀请记录仍可查看。')).toBeVisible()
  await expect(page.getByRole('button', { name: '绑定邀请码' })).toHaveCount(0)
  await expect(page.getByText('已邀请 2 人')).toBeVisible()
})

test('order_cooperation_enabled=false 时隐藏邀请与更换队友并拦截选人页', async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem('delta-h5:session:' + location.host + ':player', 'player-token')
  })
  await fixtureApi(page, r => {
    const p = new URL(r.request().url()).pathname
    if (p.endsWith('/system/config/site')) return ok(r, { order_cooperation_enabled: 'false' })
    if (p.endsWith('/player/profile')) return ok(r, { id: 1, nickname: '主打手' })
    if (p.endsWith('/player/work/9')) {
      return ok(r, {
        id: 9,
        orderNo: 'ORD009',
        productName: '双排护航',
        status: 'IN_PROGRESS',
        playerId: 1,
        amount: '100.00',
        teammates: [{ id: 55, playerId: 2, nickname: '队友乙', status: 'ACCEPTED' }],
      })
    }
    if (p.endsWith('/player/order/9/progress')) return ok(r, [])
    return ok(r, [])
  })
  await page.goto('/work/player/orders/9')
  await expect(page.getByText('队友乙 · 在队')).toBeVisible()
  await expect(page.getByRole('link', { name: '邀请队友' })).toHaveCount(0)
  await expect(page.getByRole('link', { name: '更换队友' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '移除队友' })).toBeVisible()

  await page.goto('/work/player/orders/9/invite')
  await expect(page.getByText('协同打单功能已关闭，暂不支持邀请或更换队友。')).toBeVisible()
})
