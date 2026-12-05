import { expect, type Page } from '@playwright/test'
import { fixtureApi, test } from './apiFixture'

function setUserSession(page: Page) {
  return page.addInitScript(() => {
    localStorage.setItem(`delta-h5:session:${location.host}:user`, 'motion-pack-token')
  })
}

test('五星评分微弹跳同步原生评分选择并兼容减少动态效果', async ({ page }) => {
  await setUserSession(page)
  await fixtureApi(page, route => {
    const path = new URL(route.request().url()).pathname
    if (path === '/api/order/11') {
      return route.fulfill({ json: { code: 200, data: { id: 11, productName: '战区双排', status: 'CONFIRMED' } } })
    }
    return route.fulfill({ json: { code: 200, data: {} } })
  })
  await page.goto('/reviews/new?orderId=11')
  const stars = page.locator('.spring-stars .star-btn')
  await expect(stars).toHaveCount(5)
  await stars.nth(3).click()
  await expect(page.getByLabel('评分')).toHaveValue('4')
  await expect(page.locator('.rating-tag').first()).toContainText('很好')

  await page.emulateMedia({ reducedMotion: 'reduce' })
  await stars.nth(4).click()
  await expect(page.getByLabel('评分')).toHaveValue('5')
  await expect(page.locator('.rating-tag').first()).toContainText('超赞')
})

test('会员前弧光海报流与 3D 霓虹套餐轮播联动单选按钮且不超宽', async ({ page }) => {
  await setUserSession(page)
  await fixtureApi(page, route => {
    const path = new URL(route.request().url()).pathname
    if (path === '/api/user/membership') {
      return route.fulfill({
        json: {
          code: 200,
          data: {
            enabled: true,
            tier: { name: '白银会员', minSpend: 0, discountRate: 0.95 },
            netSpend: 75,
            nextTier: { name: '金牌会员' },
            nextThreshold: 100,
          },
        },
      })
    }
    if (path === '/api/user/wallet') return route.fulfill({ json: { code: 200, data: { balance: '88.00' } } })
    if (path === '/api/system/recharge-packages') {
      return route.fulfill({
        json: {
          code: 200,
          data: [
            { id: 'pkg-50', name: '入门档', amount: '50', bonus: '5' },
            { id: 'pkg-100', name: '主力档', amount: '100', bonus: '15' },
            { id: 'pkg-300', name: '尊享档', amount: '300', bonus: '60' },
          ],
        },
      })
    }
    return route.fulfill({ json: { code: 200, data: {} } })
  })

  await page.goto('/account/membership')
  const posters = page.locator('.living-posters')
  await expect(posters).toBeVisible()
  await expect(posters.locator('.poster-card')).toHaveCount(8)
  await expect(posters.getByRole('link', { name: '前往充值解锁' })).toHaveAttribute('href', '/wallet/recharge')
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true)

  await page.goto('/wallet/recharge')
  const carousel = page.locator('.neon-carousel')
  await expect(carousel).toBeVisible()
  const neonCards = carousel.locator('.neon-card')
  await expect(neonCards).toHaveCount(3)
  await neonCards.nth(1).click()
  await expect(page.locator('.package-choice input[type="radio"]').nth(1)).toBeChecked()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true)
})

test('液态搜索栏、红心点赞与纸飞机发送触发反馈并保持页面正常提交', async ({ page }) => {
  await setUserSession(page)
  const sentBodies: string[] = []
  let favCalls = 0
  let favorited = false
  await fixtureApi(page, async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    if (path === '/api/app/category') return route.fulfill({ json: { code: 200, data: [{ id: 1, name: '双排' }] } })
    if (path === '/api/app/product/list') return route.fulfill({ json: { code: 200, data: { records: [], pages: 1 } } })
    if (path === '/api/app/product/4') {
      return route.fulfill({ json: { code: 200, data: { id: 4, name: '双排陪练', price: 68, status: 1 } } })
    }
    if (path === '/api/user/favorites/4/status') return route.fulfill({ json: { code: 200, data: { favorited } } })
    if (path === '/api/user/favorites/4' && req.method() === 'POST') {
      favCalls++
      favorited = true
      return route.fulfill({ json: { code: 200, data: {} } })
    }
    if (path === '/api/common/chat/session/17') {
      return route.fulfill({ json: { code: 200, data: { id: 17, targetType: 'PLAYER', targetName: '小青', status: 'ACTIVE', unreadCount: 0 } } })
    }
    if (path === '/api/common/chat/message/list') return route.fulfill({ json: { code: 200, data: { records: [], pages: 1 } } })
    if (path === '/api/common/chat/message/send' && req.method() === 'POST') {
      sentBodies.push(req.postData() ?? '')
      return route.fulfill({
        json: { code: 200, data: { id: 99, type: 'TEXT', senderType: 'USER', content: '晚上开黑', createdAt: '2026-12-05 12:00' } },
      })
    }
    return route.fulfill({ json: { code: 200, data: {} } })
  })

  await page.goto('/catalog?search=1')
  const searchForm = page.locator('.goo-search-form')
  await expect(searchForm).toBeVisible()
  const searchInput = searchForm.getByRole('textbox', { name: '服务名称' })
  expect(await searchInput.evaluate(el => getComputedStyle(el).borderTopWidth)).toBe('0px')
  await searchInput.focus()
  await searchInput.fill('双排')
  await expect(searchForm).toHaveClass(/is-expanded/)

  await page.goto('/products/4')
  const heartBtn = page.locator('.heart-burst-btn').first()
  await expect(heartBtn).toBeVisible()
  await heartBtn.click()
  await expect.poll(() => favCalls).toBe(1)
  await expect(heartBtn).toHaveAttribute('aria-pressed', 'true')

  await page.goto('/messages/17')
  const msgInput = page.getByRole('textbox', { name: '消息', exact: true })
  await msgInput.fill('晚上开黑')
  const sendBtn = page.locator('.plane-send-btn')
  await expect(sendBtn).toBeVisible()
  await sendBtn.click()
  await expect.poll(() => sentBodies.length).toBe(1)
})

test('我的页等级卡、无标题下单提示与购物车数量闭环', async ({ page }) => {
  await setUserSession(page)
  await fixtureApi(page, route => {
    const path = new URL(route.request().url()).pathname
    if (path === '/api/user/profile') return route.fulfill({ json: { code: 200, data: { id: 7, nickname: '测试玩家' } } })
    if (path === '/api/user/wallet') return route.fulfill({ json: { code: 200, data: { balance: '66.00' } } })
    if (path === '/api/user/membership') {
      return route.fulfill({
        json: {
          code: 200,
          data: {
            enabled: true,
            tier: { name: '白银会员', minSpend: 0, discountRate: 0.95 },
            netSpend: 75,
            nextTier: { name: '金牌会员' },
            nextThreshold: 100,
          },
        },
      })
    }
    if (path === '/api/system/config/site') return route.fulfill({ json: { code: 200, data: { order_purchase_enabled: 'true' } } })
    if (path === '/api/app/product/9') {
      return route.fulfill({
        json: {
          code: 200,
          data: {
            id: 9,
            name: '战术双排',
            price: 30,
            status: 1,
            preOrderNotice: '<p>请提前准备语音</p>',
            preOrderNoticeRevision: 'rev-9',
          },
        },
      })
    }
    if (path === '/api/app/product/9/skus') return route.fulfill({ json: { code: 200, data: { required: false, items: [] } } })
    return route.fulfill({ json: { code: 200, data: {} } })
  })

  await page.goto('/account')
  const spotlight = page.locator('.member-spotlight')
  await expect(spotlight).toBeVisible()
  await expect(spotlight.getByRole('link', { name: /白银会员/ })).toHaveAttribute('href', '/account/membership')

  await page.goto('/products/9')
  await page.getByRole('button', { name: '购物车', exact: true }).click()
  const cartDialog = page.getByRole('dialog', { name: '购物车' })
  await cartDialog.getByRole('button', { name: '加入当前商品' }).click()
  await cartDialog.getByRole('button', { name: '增加数量' }).click()
  await expect(cartDialog.getByRole('link', { name: '去结算' })).toHaveAttribute('href', '/checkout/9?qty=2&cart=1')
  await cartDialog.getByRole('button', { name: '关闭' }).click()

  await page.getByRole('link', { name: '立即购买' }).click()
  const noticeDialog = page.getByRole('dialog', { name: '下单前提示' })
  await expect(noticeDialog).toBeVisible()
  await expect(noticeDialog.locator('h2')).toHaveCount(0)
  await expect(noticeDialog).toContainText('请提前准备语音')
})
