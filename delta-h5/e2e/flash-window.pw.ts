import { expect } from '@playwright/test'
import { test, fixtureApi } from './apiFixture'

const product = { id: 17, name: '秒杀窗口测试商品', price: 20, sellStatus: 1 }
for (const sync of [true, false]) {
  test(sync ? '专供商品到点才可购买、秒杀深链结束后不回退' : '普通商品不随秒杀结束下架', async ({ page }) => {
    let startsAt = 0, endsAt = 0
    await fixtureApi(page, async route => {
      const url = new URL(route.request().url())
      expect(route.request().method()).toBe('GET')
      let data: unknown
      switch (url.pathname) {
        case '/api/system/config/site':
          data = { order_purchase_enabled: 'true' }
          break
        case '/api/product/flash-sale/active': {
          const now = Date.now()
          if (!startsAt) { startsAt = now + 1400; endsAt = now + 4400 }
          data = { id: 8, serverNow: now, startsAtMs: startsAt, endsAtMs: endsAt, price: '8.00', remainingStock: 5,
            active: now >= startsAt && now < endsAt, state: now < startsAt ? 'UPCOMING' : now < endsAt ? 'LIVE' : 'ENDED',
            purchaseRestricted: sync, nextTransitionAt: now < startsAt ? startsAt : now < endsAt ? endsAt : undefined }
          break
        }
        case '/api/app/product/17': data = { product }; break
        case '/api/order/review/product/17': data = { records: [], pages: 1 }; break
        default: data = {}
      }
      await route.fulfill({ json: { code: 200, data } })
    })
    await page.goto(sync ? '/products/17?flash=8' : '/products/17')
    if (sync) await expect(page.getByText('秒杀尚未开始')).toBeVisible()
    const buy = page.getByRole('link', { name: '立即抢购' })
    await expect(buy).toHaveAttribute('href', /\?flash=8$/)
    await expect(buy).toHaveCount(0, { timeout: 9000 })
    if (sync) {
      await expect(page.getByText('当前不是该秒杀活动的购买时段')).toBeVisible()
      await expect(page.getByRole('link', { name: '立即购买' })).toHaveCount(0)
    } else {
      const ordinary = page.getByRole('link', { name: '立即购买' })
      await expect(ordinary).toHaveAttribute('href', /\/checkout\/17$/)
    }
  })
}
