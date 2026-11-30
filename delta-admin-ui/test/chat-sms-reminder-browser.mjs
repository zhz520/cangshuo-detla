// Verify the compiled settings form with the existing isolated admin API fixture.
import assert from 'node:assert/strict'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { serveDist, session, origin, ok } from './admin-routes-browser-fixture.mjs'

const driver = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(driver) ? pathToFileURL(driver).href : driver)
const close = await serveDist(fileURLToPath(new URL('../dist', import.meta.url)))
let browser
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  const key = 'chat.sms_remind.enabled', name = '启用聊天短信提醒'
  let value = 'true'
  const writes = []
  const { page, ctx, issues } = await session(browser, { override({ pathname, method, req }) {
    if (method === 'GET' && pathname === '/system/config/list') {
      return ok([{ id: 18, configKey: key, configName: name, configValue: value, valueType: 'boolean', configGroup: '短信配置' }])
    }
    if (method === 'PUT' && pathname === '/system/config/batch') {
      const rows = req.postDataJSON()
      assert.deepEqual(rows, [{ id: 18, configKey: key, configValue: value === 'true' ? 'false' : 'true' }])
      value = rows[0].configValue
      writes.push(value)
      return ok(null)
    }
  } })
  try {
    await page.goto(origin + '/system/config?tab=sms', { waitUntil: 'domcontentloaded' })
    const toggle = page.getByRole('switch', { name, exact: true })
    await toggle.waitFor({ state: 'attached' })
    assert.equal(await toggle.isChecked(), true)
    for (const next of [false, true]) {
      await page.locator('.el-switch').filter({ has: toggle }).click()
      await Promise.all([page.waitForResponse(r => r.url().endsWith('/system/config/batch')),
        page.getByRole('button', { name: '保存更改', exact: true }).click()])
      await page.reload({ waitUntil: 'domcontentloaded' })
      await toggle.waitFor({ state: 'attached' })
      assert.equal(await toggle.isChecked(), next)
    }
    assert.deepEqual(writes, ['false', 'true'])
    assert.deepEqual([...issues], [])
    console.log('PASS chat SMS reminder switch: off/on both persisted after reload')
  } finally { await ctx.close() }
} finally { await browser?.close(); await close() }
