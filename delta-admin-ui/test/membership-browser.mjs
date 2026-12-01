// Dev-source browser regression; does not build or publish. Uses only seeded loopback responses.
import assert from 'node:assert/strict'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { createServer } from 'vite'
import { assertResolvedComponents, ok, session } from './admin-routes-browser-fixture.mjs'

const moduleId = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(moduleId) ? pathToFileURL(moduleId).href : moduleId)
const vite = await createServer({
  root: fileURLToPath(new URL('../', import.meta.url)),
  server: { host: '127.0.0.1', port: 0, hmr: false },
})
let browser
try {
  await vite.listen()
  const base = 'http://127.0.0.1:' + vite.httpServer.address().port
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aRVkAAAAASUVORK5CYII=', 'base64')
  const media = '/file/2026/01/01/0123456789abcdef0123456789abcdef.png'
  let state = { enabled: true, automaticIconCodes: ['NORMAL', 'SILVER'], tiers: [
    { code: 'NORMAL', name: '普通会员', minSpend: 0, discountRate: 1 },
    { code: 'SILVER', name: '白银会员', minSpend: 500, discountRate: 0.98 },
  ] }
  let reads = 0, uploads = 0, writes = 0
  const { page, ctx, issues } = await session(browser, { base, override: ({ pathname, method, req }) => {
    if (pathname === '/admin/membership' && method === 'GET') {
      reads++
      return ok(state)
    }
    if (pathname === '/admin/membership/icon' && method === 'POST') {
      uploads++
      assert.match(req.headers()['content-type'], /^multipart\/form-data; boundary=/)
      assert.match(req.postData(), /filename="badge.png"/)
      return ok(media)
    }
    if (pathname === '/admin/membership' && method === 'PUT') {
      writes++
      const { enabled, tiers } = req.postDataJSON()
      state = { enabled, automaticIconCodes: tiers.filter(t => !t.iconKey).map(t => t.code), tiers:
        tiers.map((t, i) => ({ ...t, rank: i + 1, iconKey: t.iconKey ?? 'lv' + (i + 1) })) }
      return ok(state)
    }
  } })
  await ctx.route(base + media, route => route.fulfill({ contentType: 'image/png', body: png }))
  await page.goto(base + '/system/config?tab=membership&keep=1')
  await page.waitForURL(base + '/marketing/membership?keep=1')
  await page.getByRole('heading', { name: '会员等级', exact: true, level: 2 }).waitFor()
  const rows = page.locator('.el-table__body tbody tr')
  await rows.nth(1).locator('svg.membership-badge use[href$="#lv2"]').waitFor()
  const sprite = await ctx.request.get(base + '/static/membership-icons.svg')
  assert.match(sprite.headers()['content-type'], /^image\/svg\+xml/)
  assert.match(await sprite.text(), /<symbol id="lv8"/)
  const reopened = page.getByRole('button', { name: '设置 普通会员 图标' })
  await reopened.click()
  const dialog = page.getByRole('dialog', { name: '设置等级图标' })
  await dialog.getByText('LV8', { exact: true }).click()
  const size = dialog.getByRole('spinbutton')
  await size.fill('36')
  await size.press('Tab')
  await dialog.locator('input[type=file]').setInputFiles({ name: 'badge.svg', mimeType: 'image/svg+xml', buffer: Buffer.from('<svg/>') })
  await dialog.getByRole('alert').getByText('请选择 PNG 或 JPG 图片。').waitFor()
  assert.equal(uploads, 0)
  await dialog.locator('input[type=file]').setInputFiles({ name: 'badge.png', mimeType: 'image/png', buffer: png })
  await dialog.locator('.icon-preview img').waitFor()
  await dialog.getByRole('button', { name: '应用' }).click()
  await rows.first().locator('img[src="' + media + '"][width="36"]').waitFor()
  await page.getByRole('button', { name: '保存配置' }).click()
  await page.getByText('会员等级已保存').waitFor()
  await page.reload()
  const image = rows.first().locator('img[src="' + media + '"][width="36"]')
  await image.waitFor()
  await page.waitForFunction(url => [...document.images].some(img => img.getAttribute('src') === url && img.naturalWidth === 1), media)
  assert.deepEqual(state.tiers[0], { code: 'NORMAL', name: '普通会员', minSpend: 0, discountRate: 1, rank: 1,
    iconKey: 'lv8', iconUrl: media, iconSize: 36 })
  assert.equal(uploads, 1)
  assert.equal(writes, 1)
  assert.ok(reads >= 2)
  await assertResolvedComponents(page)
  assert.deepEqual([...issues], [])
  await ctx.route(base + media, route => route.fulfill({ status: 404 }))
  await page.reload()
  await rows.first().locator('svg.membership-badge use[href$="#lv8"]').waitFor()
  await ctx.close()
  console.log('PASS PC legacy link, ordinal fallback, icon selection, invalid/valid file, preview, save and reload')

  for (const [scenario, auth, target] of [
    ['normal', 'admin', '/h5/marketing/membership'],
    ['permission-denied', 'admin', '/h5/403'],
    ['normal', 'cs', '/h5/403'],
  ]) {
    let configReads = 0
    const mobile = await session(browser, { base, h5: true, theme: 'dark', scenario, auth,
      override: ({ pathname }) => { if (pathname === '/admin/membership') configReads++ },
    })
    await mobile.page.goto(base + '/h5/system/config?tab=membership')
    await mobile.page.waitForURL(base + target)
    if (target.endsWith('403')) {
      await mobile.page.getByRole('main').getByRole('heading', { name: '403', exact: true }).waitFor()
      assert.equal(configReads, 0)
    } else {
      await mobile.page.getByRole('heading', { name: '会员等级', exact: true, level: 2 }).waitFor()
      await mobile.page.locator('svg.membership-badge use[href$="#lv1"]').waitFor()
      assert.equal(configReads, 1)
    }
    assert.deepEqual([...mobile.issues], [])
    await mobile.ctx.close()
    console.log('PASS staff H5 legacy link:', auth, scenario, target)
  }
} finally {
  await browser?.close()
  await vite.close()
}
