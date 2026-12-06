import { expect, type Page } from '@playwright/test'
import { fixtureApi, test } from './apiFixture'

function setUserSession(page: Page) {
  return page.addInitScript(() => {
    localStorage.setItem(`delta-h5:session:${location.host}:user`, 'commerce-1480-token')
  })
}

test('附加服务加价、期望时段、快捷大区与结算页数量步进无闪烁滚动', async ({ page }) => {
  await setUserSession(page)
  let submittedBody: Record<string, unknown> | undefined
  await fixtureApi(page, async route => {
    const req = route.request()
    const url = new URL(req.url())
    const path = url.pathname
    if (path === '/api/system/config/site') return route.fulfill({ json: { code: 200, data: { order_purchase_enabled: 'true' } } })
    if (path === '/api/product/119') {
      return route.fulfill({
        json: {
          code: 200,
          data: {
            id: 119,
            categoryId: 3,
            name: '王牌护航',
            price: 20,
            status: 1,
            minOrderQuantity: 1,
            maxOrderQuantity: 10,
            addons: [
              { id: 801, name: '全程语音指挥', price: 15, description: '高胜率指挥' },
              { id: 802, name: '加急优先排单', price: 20, description: '10分钟内开打' },
            ],
          },
        },
      })
    }
    if (path === '/api/app/product/119/skus') return route.fulfill({ json: { code: 200, data: { required: false, items: [] } } })
    if (path === '/api/product/category/3/form-fields') {
      return route.fulfill({
        json: {
          code: 200,
          data: [
            { id: 1, fieldLabel: '游戏大区', fieldType: 'TEXT', required: 1, placeholder: '请选择或填写大区' },
            { id: 2, fieldLabel: '游戏ID', fieldType: 'TEXT', required: 1, placeholder: '请输入游戏ID' },
          ],
        },
      })
    }
    if (path === '/api/user/coupons/mine') return route.fulfill({ json: { code: 200, data: [] } })
    if (path === '/api/app/players/categories') return route.fulfill({ json: { code: 200, data: [] } })
    if (path === '/api/user/game-info/list/3') return route.fulfill({ json: { code: 200, data: [] } })
    if (path === '/api/order/quote') {
      const qty = Number(url.searchParams.get('quantity') || '1')
      const addonsParam = (url.searchParams.get('addonIds') || '').split(',').filter(Boolean)
      const addonAmount = (addonsParam.includes('801') ? 15 : 0) + (addonsParam.includes('802') ? 20 : 0)
      const baseAmount = 20 * qty
      const amount = baseAmount + addonAmount
      // Small delay to verify the quote card stays mounted (zero flicker) while refreshing!
      await new Promise(r => setTimeout(r, 80))
      return route.fulfill({
        json: {
          code: 200,
          data: {
            productId: 119,
            productName: '王牌护航',
            quantity: qty,
            unitPrice: 20,
            baseAmount: baseAmount.toFixed(2),
            addonAmount: addonAmount.toFixed(2),
            addons: addonsParam.map(id => (id === '801' ? { id: 801, name: '全程语音指挥', price: 15 } : { id: 802, name: '加急优先排单', price: 20 })),
            amount: amount.toFixed(2),
          },
        },
      })
    }
    if (path === '/api/order' && req.method() === 'POST') {
      submittedBody = req.postDataJSON() as Record<string, unknown>
      return route.fulfill({ json: { code: 200, data: { id: 901 } } })
    }
    if (path === '/api/order/901') return route.fulfill({ json: { code: 200, data: { id: 901, orderNo: 'D901', productName: '王牌护航', amount: '55.00', status: 'PENDING_PAYMENT' } } })
    if (path === '/api/user/wallet') return route.fulfill({ json: { code: 200, data: { balance: '100.00' } } })
    return route.fulfill({ json: { code: 200, data: {} } })
  })

  await page.goto('/checkout/119')
  const quoteCard = page.locator('.quote-summary')
  await expect(quoteCard).toBeVisible()
  await expect(quoteCard.locator('.checkout-amount')).toContainText('¥20.00')

  // Clicking '+' must NOT unmount .quote-summary while quote is refreshing.
  const plusBtn = page.getByRole('button', { name: '增加购买数量' })
  await plusBtn.click()
  await expect(quoteCard).toBeVisible()
  await expect(quoteCard.locator('.checkout-amount')).toContainText('¥40.00')

  // Toggle add-on + pick preferred time + pick quick game region.
  await page.getByRole('button', { name: /全程语音指挥/ }).click()
  await expect(quoteCard.locator('.checkout-amount')).toContainText('¥55.00')

  await page.getByRole('button', { name: '今晚 20:00' }).click()
  await page.getByRole('button', { name: '微信区' }).click()
  await page.getByLabel(/游戏ID/).fill('DeltaAce')

  await page.getByRole('button', { name: '提交订单' }).click()
  await expect(page).toHaveURL(/\/orders\/901\/pay/)
  expect(submittedBody?.addonIds).toEqual(['801'])
  expect(submittedBody?.preferredTime).toBe('今晚 20:00')
  expect((submittedBody?.extraFields as Record<string, string>)?.['游戏大区']).toBe('微信区')
})

test('跨商品购物车多选合并结算并完成原子余额一键支付', async ({ page }) => {
  await setUserSession(page)
  await page.addInitScript(() => {
    sessionStorage.setItem(
      'delta-h5:cart:u:7',
      JSON.stringify([
        { product: '101', sku: '', player: '', title: '双排护航', spec: '', qty: 1, addons: ['801'], addonNames: ['语音指挥'] },
        { product: '102', sku: '', player: '', title: '段位冲刺', spec: '', qty: 2 },
      ]),
    )
  })

  let paidBatch = false
  await fixtureApi(page, route => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    if (path === '/api/user/profile') return route.fulfill({ json: { code: 200, data: { id: 7, nickname: '合单玩家' } } })
    if (path === '/api/system/config/site') return route.fulfill({ json: { code: 200, data: { order_purchase_enabled: 'true' } } })
    if (path === '/api/product/101') return route.fulfill({ json: { code: 200, data: { id: 101, categoryId: 1, name: '双排护航', price: 100, status: 1 } } })
    if (path === '/api/product/102') return route.fulfill({ json: { code: 200, data: { id: 102, categoryId: 1, name: '段位冲刺', price: 60, status: 1 } } })
    if (path === '/api/product/category/1/form-fields') {
      return route.fulfill({ json: { code: 200, data: [{ id: 1, fieldLabel: '游戏大区', fieldType: 'TEXT', required: 1 }] } })
    }
    if (path === '/api/order/batch/quote' && req.method() === 'POST') {
      return route.fulfill({
        json: {
          code: 200,
          data: {
            items: [
              { productId: 101, productName: '双排护航', quantity: 1, amount: '115.00' },
              { productId: 102, productName: '段位冲刺', quantity: 2, amount: '120.00' },
            ],
            totalAmount: '235.00',
            totalQuantity: 3,
          },
        },
      })
    }
    if (path === '/api/order/batch' && req.method() === 'POST') {
      return route.fulfill({
        json: {
          code: 200,
          data: {
            batchNo: 'B202612060001',
            totalAmount: '235.00',
            itemCount: 2,
            status: 'PENDING_PAYMENT',
            orders: [
              { id: 1001, orderNo: 'D1001', productName: '双排护航', amount: '115.00', status: 'PENDING_PAYMENT' },
              { id: 1002, orderNo: 'D1002', productName: '段位冲刺', amount: '120.00', status: 'PENDING_PAYMENT' },
            ],
          },
        },
      })
    }
    if (path === '/api/order/batch/B202612060001') {
      const status = paidBatch ? 'PAID' : 'PENDING_PAYMENT'
      return route.fulfill({
        json: {
          code: 200,
          data: {
            batchNo: 'B202612060001',
            totalAmount: '235.00',
            itemCount: 2,
            status,
            orders: [
              { id: 1001, orderNo: 'D1001', productName: '双排护航', amount: '115.00', status },
              { id: 1002, orderNo: 'D1002', productName: '段位冲刺', amount: '120.00', status },
            ],
          },
        },
      })
    }
    if (path === '/api/pay/batch/B202612060001/balance' && req.method() === 'POST') {
      paidBatch = true
      return route.fulfill({ json: { code: 200, data: { batchNo: 'B202612060001', paidCount: 2, totalAmount: '235.00' } } })
    }
    if (path === '/api/user/wallet') return route.fulfill({ json: { code: 200, data: { balance: paidBatch ? '265.00' : '500.00' } } })
    return route.fulfill({ json: { code: 200, data: {} } })
  })

  await page.goto('/checkout/cart')
  await expect(page.getByText('双排护航')).toBeVisible()
  await expect(page.getByText('段位冲刺')).toBeVisible()
  await expect(page.locator('.checkout-submit')).toContainText('¥235.00')

  await page.getByRole('button', { name: '微信区' }).click()
  await page.getByRole('button', { name: '提交合并订单' }).click()
  await expect(page).toHaveURL(/\/orders\/batch\/B202612060001\/pay/)

  await page.getByRole('button', { name: '余额一键合并支付' }).click()
  await expect(page.getByText('已全部支付')).toBeVisible()
})
