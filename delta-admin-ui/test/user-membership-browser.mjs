// Real production bundle, isolated loopback transport. No customer data or backend.
import assert from 'node:assert/strict'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { ok, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'

const moduleId = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(moduleId) ? pathToFileURL(moduleId).href : moduleId)
const stop = await serveDist(fileURLToPath(new URL('../dist/', import.meta.url)).replace(/[\\/]$/, ''))
const normal = { id: 127, code: 'BASE', name: '基础会员', discountRate: 1, rank: 1, iconKey: 'lv1' }
const gold = { id: 36811, code: 'GOLD', name: '黄金会员', discountRate: 0.95, rank: 2, iconKey: 'lv2' }
let browser
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  for (const [auth, demo, h5] of [['admin', false, false], ['admin', false, true], ['cs', false, false], ['admin', true, false]]) {
    let level = null, reads = 0, optionsReads = 0, reject = true
    const writes = []
    const { ctx, page, issues } = await session(browser, { auth, h5, override: ({ method, pathname, req }) => {
      // Even with user-management grants, the demo identity remains read-only.
      if (demo && pathname === '/cs/permissions') return ok(['demo.read', 'user.read', 'user.manage'])
      if (demo && pathname === '/admin/demo/overview') return ok({ total: 1 })
      if (method === 'GET' && pathname === `/${auth}/user/list`) {
        reads++
        return ok({ total: 1, records: [{ id: 357, nickname: '合成用户', status: 1,
          customerMembership: level ? gold : normal, manualLevelId: level, isManualMembership: level !== null }] })
      }
      if (method === 'GET' && pathname === '/admin/user/membership-levels') {
        optionsReads++
        if (optionsReads === 1) return { status: 503, body: { code: 503, msg: '合成读失败' } }
        return ok([normal, gold])
      }
      if (method === 'PUT' && pathname === '/admin/user/357/membership-level') {
        const body = req.postDataJSON()
        writes.push(body)
        if (reject) { reject = false; return { status: 403, body: { code: 403, msg: '无权限' } } }
        level = body.manualLevelId
        return ok(null)
      }
    } })
    try {
      if (h5) await page.setViewportSize({ width: 320, height: 720 })
      await page.goto(origin + (h5 ? '/h5' : '') + '/user/list')
      const edit = page.getByRole('button', { name: '设置等级', exact: true })
      if (demo || auth === 'cs') {
        await page.getByText(demo ? '演示账号仅可查看' : normal.name, { exact: true }).waitFor()
        assert.equal(await edit.count(), 0)
        assert.deepEqual([optionsReads, writes.length], [0, 0])
        console.log('PASS read-only membership UI:', demo ? 'demo' : 'CS')
      } else {
        const row = page.getByRole('row').filter({ hasText: '合成用户' }).first()
        await row.getByText(normal.name, { exact: true }).waitFor()
        const dialog = page.getByRole('dialog', { name: /设置等级/ })
        const save = dialog.getByRole('button', { name: '保存', exact: true })
        await edit.first().click()
        await dialog.getByRole('button', { name: '重试' }).click()
        await dialog.locator('.el-select__wrapper').click()
        const goldChoice = page.getByRole('option', { name: /黄金会员/ })
        assert.match(await goldChoice.textContent(), /9\.5 折/)
        assert.equal(await goldChoice.locator('svg').count(), 1)
        await goldChoice.click()
        await save.click()
        await dialog.getByRole('alert').filter({ hasText: '没有权限' }).waitFor()
        assert.equal(level, null)
        const before = reads
        await save.click()
        await dialog.waitFor({ state: 'hidden' })
        await row.getByText(gold.name, { exact: true }).waitFor()
        await row.getByText('手动', { exact: true }).waitFor()
        assert.ok(reads > before, 'successful write triggers server reread')
        await page.reload()
        await edit.first().click()
        await dialog.locator('.el-select__wrapper').click()
        await page.getByRole('option', { name: '按消费自动计算' }).click()
        await save.click()
        await dialog.waitFor({ state: 'hidden' })
        await row.getByText(normal.name, { exact: true }).waitFor()
        await row.getByText('手动', { exact: true }).waitFor({ state: 'detached' })
        assert.deepEqual(writes, [{ manualLevelId: gold.id }, { manualLevelId: gold.id }, { manualLevelId: null }])
        console.log('PASS admin GET failure + retry, PUT 403, assign, reread, reload and restore:', h5 ? '320px /h5' : 'desktop')
      }
      assert.deepEqual([...issues], [])
    } catch (error) {
      console.error('fixture state:', { auth, demo, h5, path: new URL(page.url()).pathname, reads, optionsReads, issues: [...issues] })
      throw error
    } finally { await ctx.close() }
  }
} finally { await browser?.close(); await stop() }
