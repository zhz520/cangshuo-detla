// node test/refund-decisions-browser.mjs <current local admin dist>. All API calls are intercepted.
import assert from 'node:assert/strict'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { serveDist, session, origin, ok } from './admin-routes-browser-fixture.mjs'

const supplied = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(supplied) ? pathToFileURL(supplied).href : supplied)
const closeServer = await serveDist(path.resolve(process.argv[2] || 'dist'))
const browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
try {
  for (const [auth, h5, theme] of [['admin', false, 'default'], ['cs', true, 'dark']]) {
    const rows = ['REQUESTED', 'CS_REVIEWING', 'FAILED', 'CS_REVIEWED', 'REQUESTED']
      .map((status, idx) => ({ id: idx + 1, orderNo: 'QA-' + (idx + 1), status, amount: 8, decisionInScope: idx !== 4 }))
    const posts = []
    const { ctx, page, issues } = await session(browser, { auth, h5, theme, override({ pathname, method, req }) {
      if (pathname === '/cs/permissions') return ok(['order.refund'])
      if (method === 'GET' && pathname === '/' + auth + '/refunds') return ok({ records: rows, total: rows.length })
      const match = /^\/cs\/refunds\/(\d+)\/(approve|reject|retry)$/.exec(pathname)
      if (method === 'POST' && match) {
        posts.push([match[2], req.postDataJSON()])
        rows[Number(match[1]) - 1].status = match[2] === 'reject' ? 'ADMIN_REJECTED' : 'PROCESSING'
        return ok({})
      }
    } })
    try {
      await page.goto(origin + (h5 ? '/h5/refund' : '/refund'))
      const tableRow = id => page.getByRole('row').filter({ hasText: 'QA-' + id })
      const btn = (id, name) => tableRow(id).getByRole('button', { name, exact: true })
      await btn(1, '同意退款').waitFor()
      assert.equal(await btn(4, '同意退款').count(), 1)
      assert.equal(await btn(5, '同意退款').count(), auth === 'admin' ? 1 : 0)
      assert.equal(await btn(3, '驳回').count(), 0)
      const box = page.locator('.el-message-box')
      for (const [id, action, confirmation] of [[1, '同意退款', '确认退款'], [2, '驳回', '确认驳回'], [3, '重试退款', '确认重试']]) {
        const count = posts.length
        await btn(id, action).click()
        await box.getByRole('button', { name: '取消' }).click()
        assert.equal(posts.length, count)
        await btn(id, action).click()
        assert.ok((await box.innerText()).includes('QA-' + id))
        if (id === 2) await box.locator('textarea').fill('资料不符')
        await box.getByRole('button', { name: confirmation }).click()
        await btn(id, action).waitFor({ state: 'detached' })
        assert.equal(posts.length, count + 1)
      }
      assert.deepEqual(posts.map(x => x[0]), ['approve', 'reject', 'retry'])
      assert.deepEqual(posts[1][1], { note: '资料不符' })
      assert.equal(issues.size, 0, 'browser had an unexpected request or rendering error')
      console.log(auth + (h5 ? ' /h5' : ' PC') + ': scope, cancel, confirm, refresh passed')
    } finally { await ctx.close() }
  }
} finally { await browser.close(); await closeServer() }
