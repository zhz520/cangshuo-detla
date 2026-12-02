// Filter, pagination and failure-recovery behaviours (not a route inventory test).
import assert from 'node:assert/strict'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { assertResolvedComponents, ok, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'

const id = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(id) ? pathToFileURL(id).href : id)
const stop = await serveDist(path.resolve(process.argv[2] || fileURLToPath(new URL('../dist', import.meta.url))))
let browser
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  const queries = []
  let fail = false
  const { ctx, page, issues } = await session(browser, { h5: true, reduced: true, theme: 'neumorphism',
    override({ pathname, method, req }) {
      if (!pathname.startsWith('/admin/ops-analytics/')) return
      assert.equal(method, 'GET')
      const q = Object.fromEntries(new URL(req.url()).searchParams); queries.push(q)
      if (fail) { fail = false; return { status: 503, body: { msg: '合成查询暂不可用' } } }
      if (pathname.endsWith('/refunds')) return ok({
        summary: { requests: 3, refunded: 5, paidOrders: 4, refundRate: 125, refundAmount: 90 },
        distribution: [{ reason: '服务质量', requests: 3, share: 100, refundAmount: 90 }],
        ranking: [{ productId: 12, productName: '合成商品', paidOrders: 0, refunded: 1, refundRate: null, refundAmount: 15 }],
        records: [], total: 0
      })
      const empty = q.templateId === '99'
      return ok({ summary: { registeredUsers: 3, firstOrderUsers: 2, claimed: 5, cohortRedeemed: 1, redeemed: 7, redemptionRate: 20, netDiscount: -10 },
        trend: [{ date: q.startDate, firstOrderUsers: 2 }], distribution: [], ranking: [],
        records: empty ? [] : [{ maskedNickname: q.page === '2' ? '乙**' : '甲**', firstProduct: '合成项目' }],
        page: Number(q.page), pageSize: Number(q.pageSize), total: empty ? 0 : 21 })
    } })
  try {
    await page.setViewportSize({ width: 375, height: 812 })
    const app = page.locator('.ops-topic'), button = name => app.getByRole('button', { name, exact: true })
    await page.goto(origin + '/h5/ops-analytics/customers')
    await app.getByRole('cell', { name: '甲**' }).waitFor()
    await app.getByLabel('趋势粒度').selectOption('week')
    for (const n of [30,90,7]) {
      await button('近 ' + n + ' 天').click()
      await app.getByRole('cell', { name: '甲**' }).waitFor()
      const q = queries.at(-1)
      assert.equal(q.granularity, 'week')
      assert.equal((Date.parse(q.endDate) - Date.parse(q.startDate)) / 86400000 + 1, n)
    }
    await button('下一页').click()
    await app.getByRole('cell', { name: '乙**' }).waitFor()
    assert.equal(queries.at(-1).page, '2')
    const count = queries.length
    await app.getByLabel('开始日期').fill('2030-12-31')
    await button('查询').click(); await app.getByRole('alert').waitFor()
    assert.equal(queries.length, count)
    fail = true; await button('重置').click()
    await app.getByText('合成查询暂不可用').waitFor()
    assert.equal(await app.locator('td').count(), 0)
    await button('重试').click()
    await app.getByRole('cell', { name: '甲**' }).waitFor()
    assert.equal(queries.at(-1).granularity, 'day')
    assert.equal(queries.at(-1).page, '1')
    await page.goto(origin + '/h5/ops-analytics/coupons')
    const metric = title => app.locator('.topic-metrics > div').filter({ has: page.getByText(title, { exact: true }) }).locator('dd')
    await metric('领取同期群转化率').waitFor()
    assert.equal(await metric('领取同期群转化率').innerText(), '20%')
    assert.equal(await metric('本期实际用券订单').innerText(), '7')
    await app.getByLabel('模板 ID').fill('99'); await button('查询').click()
    await app.getByText('所选时段暂无明细').waitFor()
    assert.equal(queries.at(-1).templateId, '99')
    await page.goto(origin + '/h5/ops-analytics/refunds')
    await metric('退款率').waitFor()
    assert.equal(await metric('退款率').innerText(), '125%')
    await app.getByLabel('商品排序').selectOption('rate')
    await button('查询').click()
    await app.getByRole('cell', { name: '合成商品' }).waitFor()
    assert.equal(queries.at(-1).sort, 'rate')
    await app.getByLabel('指标').selectOption('share')
    await app.locator('.category-row').getByText('100%', { exact: true }).waitFor()
    await app.getByRole('cell', { name: '—', exact: true }).waitFor()
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
    await assertResolvedComponents(page); assert.deepEqual([...issues], [])
    console.log('PASS 快捷日期 / 周粒度 / 页码 / 无效日期 / 失败重试 / 同期群与用券 / 模板空态 / 跨期退款率及原因占比')
  } finally { await ctx.close() }
} finally { await browser?.close(); await stop() }
