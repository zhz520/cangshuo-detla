import assert from 'node:assert/strict'
import { resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { PLAYER_LEVEL_ICON_PRESETS } from '../src/utils/player-level-icons.js'
import { assertResolvedComponents, ok, session, origin, serveDist } from './admin-routes-browser-fixture.mjs'

const moduleId = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(process.env.QA_PLAYWRIGHT_MODULE ? pathToFileURL(moduleId).href : moduleId)
const stop = await serveDist(resolve(process.argv[2] || fileURLToPath(new URL('../dist', import.meta.url))))
const browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE })
try {
  const media = '/file/2026/12/07/0123456789abcdef0123456789abcdef.png'
  const rows = [{ id: 1, name: '原分类', sortOrder: 10, status: 1, iconPreset: '', iconUrl: '' }]
  const writes = []
  const { page, ctx, issues } = await session(browser, { override: ({ pathname, method, req }) => {
    if (pathname === '/admin/player-level/list' && method === 'GET') return ok(rows)
    if (pathname === '/admin/player-level' && method === 'POST') {
      const row = { id: 2, ...req.postDataJSON() }
      writes.push(row)
      rows.push(row)
      return ok(row)
    }
    if (pathname === '/admin/player-level/2' && method === 'PUT') {
      const row = { id: 2, ...req.postDataJSON() }
      writes.push(row)
      rows[1] = row
      return ok(row)
    }
  } })
  await ctx.route(origin + media, route => route.fulfill({ contentType: 'image/png',
    body: Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aRVkAAAAASUVORK5CYII=', 'base64') }))
  const preview = page.locator('.level-preview-chip')
  await page.goto(origin + '/player-level')
  await page.getByRole('button', { name: '新增分类', exact: true }).click()
  let dialog = page.getByRole('dialog', { name: '新增等级分类' })
  await dialog.getByPlaceholder('如九转仙蛊、金牌打手、魔王护').fill('回归分类')
  const presetCount = PLAYER_LEVEL_ICON_PRESETS.length
  assert.equal(presetCount, 28)
  await dialog.locator('label.el-radio').filter({ hasText: `内置动效图标（${presetCount} 款）` }).click()
  const options = dialog.locator('.icon-picker-grid button')
  assert.equal(await options.count(), presetCount)
  assert.equal(await options.locator('svg').count(), presetCount)
  const classic = PLAYER_LEVEL_ICON_PRESETS.filter(item => item.style === 'stroke')
  assert.equal(await options.filter({ has: page.locator('svg path[fill="none"][stroke-width="1.8"]') }).count(), classic.length)
  const preset = classic.find(item => item.key === 'crest_crown')
  assert.ok(preset)
  await options.filter({ hasText: preset.label }).click()
  await preview.locator('svg path[fill="none"]').first().waitFor()
  await page.emulateMedia({ reducedMotion: 'reduce' })
  assert.equal(await preview.locator('.lvl-icon-wrap').evaluate(el => getComputedStyle(el).animationName), 'none')
  await page.emulateMedia({ reducedMotion: 'no-preference' })
  const save = async (expectedPreset, expectedUrl) => {
    await dialog.getByRole('button', { name: '保存', exact: true }).click()
    await dialog.waitFor({ state: 'hidden' })
    const row = writes.at(-1)
    assert.equal(row.name, '回归分类')
    assert.equal(row.iconPreset, expectedPreset)
    assert.equal(row.iconUrl, expectedUrl)
  }
  await save(preset.key, '')
  const row = page.getByRole('row').filter({ hasText: '回归分类' })
  await row.locator('.lvl-icon-wrap svg').waitFor()
  const edit = async () => {
    await row.getByRole('button', { name: '编辑', exact: true }).click()
    dialog = page.getByRole('dialog', { name: '编辑等级分类' })
    await dialog.waitFor()
  }
  await edit()
  await dialog.locator('label.el-radio').filter({ hasText: '不展示图标' }).click()
  await preview.waitFor({ state: 'hidden' })
  await save('', '')
  await row.locator('.lvl-icon-wrap svg').waitFor({ state: 'detached' })
  await edit()
  await dialog.locator('label.el-radio').filter({ hasText: `内置动效图标（${presetCount} 款）` }).click()
  await dialog.locator('label.el-radio').filter({ hasText: '自定义图片' }).click()
  await dialog.getByPlaceholder('或直接填写 /file/... 或 https://... 图片地址').fill(media)
  await preview.locator('img[src="' + media + '"]').waitFor()
  await save('custom', media)
  await row.locator('img[src="' + media + '"]').waitFor()
  await assertResolvedComponents(page)
  assert.equal(writes.length, 3)
  assert.deepEqual([...issues], [])
  await ctx.close()
  console.log(`PASS player-level create/edit; ${presetCount} presets, built-in/custom/none, preview and save; zero uncaught errors`)
} finally {
  await browser.close()
  await stop()
}
