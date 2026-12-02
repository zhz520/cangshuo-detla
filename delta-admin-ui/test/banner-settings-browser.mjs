import assert from 'node:assert/strict'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { origin, serveDist, session, ok } from './admin-routes-browser-fixture.mjs'
import { bannerFields, bannerValue } from '../src/utils/banner-settings.js'

const moduleId = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(moduleId) ? pathToFileURL(moduleId).href : moduleId)
const close = await serveDist(path.resolve('dist'))
let browser
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  const rows = bannerFields.map((field, i) => ({
    id: i + 1, configKey: field.key, configValue: bannerValue(field),
  }))
  let writes = 0, reads = 0
  const { page, ctx, issues } = await session(browser, { reduced: true, override: ({ pathname, method, req }) => {
    if (method === 'GET' && pathname === '/system/config/list') { reads++; return ok(rows) }
    if (method === 'PUT' && pathname === '/system/config/batch') {
      assert.deepEqual(req.postDataJSON(), [
        { ...rows[0], configValue: 'contain' }, { ...rows[1], configValue: '16/9' },
        { ...rows[2], configValue: 'fade' }, { ...rows[3], configValue: 'false' },
      ])
      for (const row of req.postDataJSON()) rows[row.id - 1] = row
      writes++
      return ok(null)
    }
  } })
  await page.goto(origin + '/system/banner')
  const fit = page.getByLabel('图片适应方式')
  const ratio = page.getByLabel('容器宽高比')
  const animate = page.getByLabel('切换方式')
  const autoplay = page.getByRole('switch', { name: '自动播放' })
  const save = page.getByRole('button', { name: '保存轮播设置' })
  const preview = page.getByRole('figure', { name: '轮播效果预览' })
  await fit.waitFor()
  assert.ok(await save.isDisabled())
  await fit.selectOption('auto')
  assert.ok(await ratio.isDisabled())
  await page.getByRole('button', { name: '取消修改' }).click()
  assert.equal(await fit.inputValue(), 'cover')
  await fit.selectOption('contain')
  await ratio.selectOption('16/9')
  await animate.selectOption('fade')
  await autoplay.focus()
  await autoplay.press('Space')
  assert.ok(await page.getByLabel('播放间隔（秒）').isDisabled())
  assert.equal(await preview.locator('img').evaluate(el => getComputedStyle(el).objectFit), 'contain')
  await preview.getByRole('button', { name: '下一张' }).click()
  await preview.getByText('2 / 2').waitFor()
  await save.click()
  await page.getByText('轮播设置已保存', { exact: true }).waitFor()
  assert.equal(reads, 2, 'one initial read plus one readback')
  await page.reload()
  await fit.waitFor()
  assert.equal(await fit.inputValue(), 'contain')
  assert.equal(await ratio.inputValue(), '16/9')
  assert.equal(await animate.inputValue(), 'fade')
  assert.equal(await autoplay.getAttribute('aria-checked'), 'false')
  assert.ok(await save.isDisabled())
  assert.equal(writes, 1)
  assert.equal(reads, 3)
  assert.deepEqual([...issues], [])
  if (process.env.DELTA_BANNER_SCREENSHOT) await page.locator('.banner-settings').screenshot({ path: process.env.DELTA_BANNER_SCREENSHOT })
  console.log('PASS admin: visual preview, draft reset, exact PUT, GET readback and refresh')
  await ctx.close()

  const demo = await session(browser, { override: ({ pathname, method }) => {
    assert.equal(method, 'GET')
    assert.notEqual(pathname, '/system/config/list')
    if (pathname === '/cs/permissions') return ok(['*', 'demo.read'])
    if (pathname === '/admin/demo/overview') return ok({ total: 0 })
  } })
  for (const route of ['/system/banner', '/system/config']) {
    await demo.page.goto(origin + route)
    await demo.page.getByText('演示账号仅可查看', { exact: true }).waitFor()
    assert.equal(await demo.page.getByRole('button', { name: /保存轮播设置|保存更改/ }).count(), 0)
    assert.equal(await demo.page.getByRole('switch', { name: '自动播放' }).count(), 0)
  }
  assert.deepEqual([...demo.issues], [])
  console.log('PASS demo: banner and system configuration routes expose no live editor or writes')
} finally {
  await browser?.close()
  await close()
}
