// Run against a local build. The shared fixture intercepts all API and external requests.
import assert from 'node:assert/strict'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { assertResolvedComponents, ok, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'

const moduleId = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(moduleId) ? pathToFileURL(moduleId).href : moduleId)
const stop = await serveDist(path.resolve(process.argv[2] || fileURLToPath(new URL('../dist', import.meta.url))))
let browser
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  for (const h5 of [false, true]) {
    const writes = [], queries = [], paths = []
    let entry = null
    const event = { id: 71, playerId: 701, orderId: 810, eventType: 'CAPTCHA_REJECTED', occurredAt: '2026-11-30T11:00:00', status: 'OPEN', mode: 'OBSERVE', whitelistHit: false }
    let denyFirst = true
    const { ctx, page, issues } = await session(browser, { h5, reduced: h5, theme: h5 ? 'dark' : 'default', override({ pathname, method, req }) {
      if (!pathname.startsWith('/admin/grab-risk/')) return
      const key = pathname.slice('/admin/grab-risk/'.length), q = new URL(req.url()).searchParams
      paths.push([method,key])
      if (method === 'GET') {
        if (key === 'overview') return ok({ totalEvents: 1, openEvents: event.status === 'OPEN' ? 1 : 0, whitelistedEvents: 0, activeWhitelist: Number(!!entry?.active), byReason: [{ reason: 'CAPTCHA_REJECTED', count: 1 }] })
        const rows = key === 'events' ? [event].filter(e => !q.get('status') || e.status === q.get('status')) : entry && (entry.active || q.get('includeRevoked') === 'true') ? [entry] : []
        queries.push(Object.fromEntries(q)); return ok({ records: rows, total: rows.length, page: 1, size: 20 })
      }
      const body = req.postDataJSON()
      if (key === 'events/71/review' && method === 'POST') {
        if (denyFirst) { denyFirst = false; return { status: 403, body: { code: 403, msg: '无权复核' } } }
        assert.deepEqual(body, { status: 'DISMISSED', note: '合成复核说明' }); Object.assign(event, body)
      } else if (key === 'whitelist' && method === 'POST') {
        assert.equal(String(body.playerId), '701'); entry = { ...body, id: 72, active: true }
      } else if (key === 'whitelist/72' && method === 'PUT') {
        assert.deepEqual(Object.keys(body).sort(), ['expiresAt','reason']); Object.assign(entry, body)
      } else if (key === 'whitelist/72' && method === 'DELETE') { entry.active = false; entry.revokedAt = '2026-12-01T12:34:56' }
      else throw Error('unexpected risk write')
      writes.push([method,key]); return ok(entry)
    } })
    try {
      if (h5) await page.setViewportSize({ width: 375, height: 812 })
      await page.goto(origin + (h5 ? '/h5' : '') + '/grab-risk')
      const app = page.locator('.ops-topic')
      const rowValue = name => h5 ? app.locator('.biz-report-row').getByText(name, { exact: true }) : app.getByRole('cell', { name, exact: true })
      await rowValue('验证码未通过').waitFor()
      await app.getByRole('heading', { name: '按原因统计事件' }).waitFor()
      await app.getByLabel('事件原因').selectOption('CAPTCHA_REJECTED')
      await app.getByRole('button', { name: '查询', exact: true }).click()
      await rowValue('验证码未通过').waitFor()
      assert.ok(queries.some(q => q.reason === 'CAPTCHA_REJECTED'))
      await app.getByRole('button', { name: '复核', exact: true }).click()
      const dlg = page.getByRole('dialog')
      await dlg.getByLabel('复核结论').selectOption('DISMISSED')
      await dlg.getByLabel('复核说明').fill('合成复核说明')
      await dlg.getByRole('button', { name: '提交复核' }).click()
      await dlg.getByRole('alert').getByText('当前账号没有此操作的权限').waitFor()
      assert.equal(writes.length, 0)
      await dlg.getByRole('button', { name: '提交复核' }).click()
      await rowValue('排除风险').waitFor()
      await app.getByLabel('复核状态').selectOption('OPEN')
      await app.getByRole('button', { name: '查询', exact: true }).click()
      await app.getByText('没有符合条件的风险事件').waitFor()
      await app.getByRole('button', { name: '限时白名单', exact: true }).click()
      await app.getByText('没有符合条件的白名单记录').waitFor()
      await app.getByRole('button', { name: '添加限时白名单' }).click()
      await dlg.getByLabel('打手 ID').fill('701')
      const future = new Date(Date.now() + 86400000 + 8 * 3600000).toISOString().slice(0,16)
      await dlg.getByLabel('到期时间').fill(future)
      await dlg.getByLabel('白名单原因').fill('合成临时维护')
      await dlg.getByRole('button', { name: '保存白名单' }).click()
      await rowValue('合成临时维护').waitFor()
      await app.getByRole('button', { name: '调整期限' }).click()
      await dlg.getByLabel('白名单原因').fill('合成延期')
      await dlg.getByRole('button', { name: '保存期限' }).click()
      await rowValue('合成延期').waitFor()
      await app.getByRole('button', { name: '移除', exact: true }).click()
      await dlg.getByRole('button', { name: '取消' }).click()
      assert.equal(writes.length, 3)
      await app.getByRole('button', { name: '移除', exact: true }).click()
      await dlg.getByRole('button', { name: '确认移除' }).click()
      await app.getByText('没有符合条件的白名单记录').waitFor()
      await app.getByLabel('显示范围').selectOption('true')
      await app.getByRole('button', { name: '查询', exact: true }).click()
      await rowValue('已移除').waitFor()
      assert.equal(writes.length, 4)
      assert.ok(queries.some(q => q.status === 'OPEN'))
      assert.ok(paths.filter(([m,k]) => m === 'GET' && k === 'overview').length >= 2)
      await assertResolvedComponents(page)
      assert.deepEqual([...issues], [])
      assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
      console.log('PASS', h5 ? 'H5' : 'PC', '事件复核、权限拒绝、白名单增改撤及回读')
    } finally { await ctx.close() }
  }
} finally { await browser?.close(); await stop() }
