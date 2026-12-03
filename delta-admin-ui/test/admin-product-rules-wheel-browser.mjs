// Run against built files only: node test/admin-product-rules-wheel-browser.mjs <dist> [screenshots]
import assert from 'node:assert/strict'
import path from 'node:path'
import { mkdir } from 'node:fs/promises'
import { pathToFileURL } from 'node:url'
import { expectShellTheme, ok, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'

const [dist, evidence] = process.argv.slice(2)
assert.ok(dist, 'provide a local dist directory')
if (evidence) await mkdir(evidence, { recursive: true })
const id = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(id) ? pathToFileURL(id).href : id)
const stop = await serveDist(path.resolve(dist))
let browser
const a11yNumber = (page, label) => page.getByRole('spinbutton', { name: label, exact: true })
const activities = [{
  id: 905001, name: '本地抽奖活动', enabled: true, maxChancesPerUser: 2, rules: '测试规则',
  prizes: [
    { id: 5, name: '谢谢参与', type: 'NONE', weight: 1, totalStock: 0, remainingStock: 0, sortOrder: 0 },
    { id: 6, name: '本地奖品', type: 'PHYSICAL', weight: 3, totalStock: 10, remainingStock: 9, sortOrder: 1 }
  ]
}]
async function noOverflow(page, selector) {
  const [body, content] = await page.locator(selector).evaluate(el => [document.documentElement.scrollWidth - innerWidth, el.scrollWidth - el.clientWidth])
  assert.ok(body <= 1 && content <= 1, `${selector} horizontal overflow: ${body}/${content}px`)
}
const screenshot = async (locator, name) => {
  if (evidence) await locator.screenshot({ path: path.join(evidence, name + '.png'), animations: 'disabled' })
}

try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  let checked = 0
  for (const h5 of [false, true]) for (const theme of ['default', 'dark', 'neumorphism']) {
    const prefix = h5 ? '/h5' : ''
    const variant = (h5 ? '390-h5-' : 'pc-') + theme
    let productSaved, activitySaved, fulfillment = 0, requests = 0
    const { page, ctx, issues } = await session(browser, {
      h5, theme, reduced: true,
      override({ pathname, method, req }) {
        if (pathname === '/admin/system/resource-stats') {
          requests++
          return undefined // Reuse the synthetic stats fixture.
        }
        if (pathname === '/product/900001' && method === 'GET') return ok({
          id: 900001, name: '规则测试商品', categoryId: 900002, price: 48, salesCount: 999,
          effectiveSales: 30, minOrderQuantity: 2, maxOrderQuantity: 5, virtualSales: 33, showSales: false,
          priceHikeEnabled: true, priceHikeStepSales: 10, priceHikeAmount: 2, priceHikeCap: 60,
          luckyWheelEnabled: true, luckyWheelId: 905001,
          preOrderNotice: '<p><strong>下单前请核对资料</strong></p><p onclick="void(0)">正常文字</p><a href="javascript:void(0)">风险链接</a><p style="position:fixed;color:#123">排版</p><a href="/terms">服务条款</a><svg></svg>'
        })
        if (pathname === '/product' && method === 'PUT') { productSaved = req.postDataJSON(); return ok(null) }
        if (pathname === '/admin/lucky-wheel/activities' && method === 'GET') return ok(activities)
        if (pathname === '/admin/lucky-wheel/activities/905001' && method === 'PUT') {
          activitySaved = req.postDataJSON(); return ok(activities[0])
        }
        if (pathname === '/admin/lucky-wheel/records' && method === 'GET') {
          const query = new URL(req.url()).searchParams
          assert.equal(query.get('size'), '50', req.url())
          if (query.has('beforeId')) {
            assert.equal(query.get('beforeId'), '875')
            return ok([{ id: 874, type: 'NONE', prizeName: '下一页记录', status: 'FULFILLED' }])
          }
          return ok([
            { id: 924, type: 'COUPON', prizeName: '本地优惠券', status: 'FULFILLED' },
            { id: 923, type: 'PHYSICAL', prizeName: '本地奖品', userId: 22, orderId: 14, status: fulfillment ? 'FULFILLED' : 'PENDING' },
            ...Array.from({ length: 48 }, (_, i) => ({ id: 922 - i, type: 'NONE', prizeName: '合成参与记录', status: 'FULFILLED' }))
          ])
        }
        if (pathname === '/admin/lucky-wheel/records/923/fulfill' && method === 'POST') {
          assert.equal(req.postData(), null)
          fulfillment++
          return ok({ id: 923, type: 'PHYSICAL', prizeName: '本地奖品', userId: 22, orderId: 14, status: 'FULFILLED' })
        }
      }
    })
    try {
      await page.goto(origin + prefix + '/dashboard')
      await expectShellTheme(page, h5, theme)
      const stats = page.getByRole('region', { name: '系统资源' })
      await stats.getByText('已启用功能模块').waitFor()
      assert.equal(await stats.locator('dt').count(), 4)
      assert.equal(requests, 1)
      await noOverflow(page, '.system-resources')
      await screenshot(stats, variant + '-stats')

      await page.goto(origin + prefix + '/product/edit/900001')
      const edit = page.getByRole('textbox', { name: '下单前弹窗提示', exact: true })
      await edit.waitFor()
      assert.equal(await a11yNumber(page, '最小下单数量').inputValue(), '2')
      await page.getByText('基础价预览：¥54.00', { exact: false }).waitFor()
      await page.locator('.product-notice-editor').getByRole('button', { name: '预览', exact: true }).click()
      const preview = page.getByLabel('下单前弹窗提示预览')
      await preview.getByText('下单前请核对资料').waitFor()
      assert.equal(await preview.locator('[onclick],[href^="javascript:"],svg,[style*="position"]').count(), 0)
      assert.equal(await preview.getByRole('link', { name: '服务条款' }).getAttribute('href'), '/terms')
      await noOverflow(page, '.product-notice-editor')
      await screenshot(page.locator('.product-notice-editor'), variant + '-notice')
      await a11yNumber(page, '最大下单数量').fill('1')
      await page.getByRole('button', { name: h5 ? '保存商品' : '提交', exact: true }).click()
      await page.getByText('最大下单数量不能小于最小下单数量').waitFor()
      assert.equal(productSaved, undefined)
      await a11yNumber(page, '最大下单数量').fill('4')
      await page.getByRole('button', { name: h5 ? '保存商品' : '提交', exact: true }).click()
      await page.waitForURL('**' + prefix + '/product/list')
      assert.deepEqual([productSaved.minOrderQuantity, productSaved.maxOrderQuantity, productSaved.virtualSales, productSaved.showSales, Number(productSaved.luckyWheelId)], [2, 4, 33, false, 905001])
      assert.doesNotMatch(productSaved.preOrderNotice, /onclick=|javascript:|<svg|position:\s*fixed/)

      await page.goto(origin + prefix + '/marketing/lucky-wheel')
      await page.getByRole('button', { name: '配置', exact: true }).click()
      await page.getByText('75.00%', { exact: true }).waitFor()
      const weight = page.getByRole('spinbutton', { name: /中奖权重/ }).nth(1)
      await weight.fill('4')
      await page.getByText('80.00%', { exact: true }).waitFor()
      await noOverflow(page, '.wheel-admin')
      await screenshot(page.locator('.prize-card').nth(1), variant + '-wheel')
      await page.getByRole('button', { name: '保存活动' }).click()
      await page.getByRole('button', { name: '配置', exact: true }).waitFor()
      assert.equal(activitySaved.prizes[1].weight, 4)
      assert.ok(!Object.hasOwn(activitySaved.prizes[1], 'remainingStock'))
      await page.getByRole('button', { name: '中奖记录' }).click()
      await page.getByRole('button', { name: '加载更多记录' }).click()
      await page.getByText('下一页记录').waitFor()
      const confirm = page.getByRole('button', { name: '确认核销' })
      await confirm.click()
      await page.getByRole('button', { name: '取消', exact: true }).last().click()
      assert.equal(fulfillment, 0)
      await confirm.click()
      await page.getByRole('button', { name: '确认已交付' }).click()
      await confirm.waitFor({ state: 'hidden' })
      assert.equal(fulfillment, 1)
      assert.ok(await page.getByText('下一页记录').isVisible(), 'fulfillment must preserve the loaded cursor page')
      assert.deepEqual([...issues], [])
      console.log('PASS', variant, 'stats + product editor + lucky wheel')
      checked++
     } catch (error) {
      if (issues.size) console.error('Local fixture diagnostics:', [...issues]);
      throw error;
    } finally { await ctx.close() }
  }
  for (const h5 of [false, true]) {
    let resourceReads = 0
    const { ctx, page, issues } = await session(browser, { h5, auth: 'cs', override({ pathname }) {
      if (pathname === '/admin/system/resource-stats') resourceReads++
    } })
    try {
      await page.goto(origin + (h5 ? '/h5/dashboard' : '/dashboard'), { waitUntil: 'networkidle' })
      assert.equal(await page.getByRole('region', { name: '系统资源' }).count(), 0)
      assert.equal(resourceReads, 0)
      assert.deepEqual([...issues], [])
      console.log('PASS', h5 ? '390-h5' : 'PC', 'CS dashboard does not request admin resource stats')
      checked++
     } catch (error) {
      if (issues.size) console.error('Local fixture diagnostics:', [...issues]);
      throw error;
    } finally { await ctx.close() }
  }
  console.log('PASS', checked, 'local browser scenarios')
} finally { await browser?.close(); await stop() }
