import { inspectToggle } from './layout-toggle-proof.mjs'
// Isolated loopback bundle and synthetic API responses; no live credentials or services.
import assert from 'node:assert/strict'
import path from 'node:path'
import { chromium } from '../../delta-h5/node_modules/playwright/index.mjs'
import { assertResolvedComponents, ok, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'

const dist = process.argv[2]
assert.ok(dist, 'usage: node test/directory-layout-browser.mjs <local-dist>')
const stop = await serveDist(path.resolve(dist))
let browser
const title = '打手目录默认布局'
const options = ['grid', 'list', 'compact'].map((id, i) => ({ id, name: ['图文卡片', '详情列表', '紧凑列表'][i] }))
const banners = [1, 2, 3].map(id => ({ id, title: '轮播 ' + id, imageUrl: '/logo.svg', sortOrder: id, status: 1, linkType: 'none' }))

try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  for (const h5 of [false, true]) {
    const prefix = h5 ? '/h5' : ''
    const shell = h5 ? 'H5' : 'PC'
    let layout = 'grid', writes = 0, bannerReads = 0
    const { page, ctx, issues } = await session(browser, { h5, override({ pathname, method, req }) {
      if (pathname === '/admin/player-layout') {
        if (method === 'PUT') {
          assert.deepEqual(req.postDataJSON(), { layout: 'compact' })
          writes++
          layout = 'compact'
        } else assert.equal(method, 'GET')
        return ok({ layout, options })
      }
      if (pathname === '/system/banner/list') { bannerReads++; return ok({ records: banners, total: banners.length }) }
      if (pathname === '/system/config/list') return ok([])
    } })
    try {
      await page.goto(origin + (h5 ? '/h5/modules' : '/dashboard'))
      if (!h5) await page.getByText('内容与活动', { exact: true }).click()
      await page.getByRole(h5 ? 'link' : 'menuitem', { name: title, exact: true }).click()
      const compact = page.getByRole('button', { name: /紧凑列表/ })
      const save = page.getByRole('button', { name: '保存布局' })
      await compact.waitFor()
      assert.ok(await save.isDisabled())
      await compact.click()
      await save.click()
      await page.getByText(title + '已保存').waitFor()
      await page.reload()
      await compact.waitFor()
      assert.equal(await compact.getAttribute('aria-pressed'), 'true')
      assert.ok(await save.isDisabled())
      assert.equal(writes, 1)
      await page.goto(origin + prefix + '/system/banner')
      const list = page.getByRole('list', { name: '轮播图列表' })
      const first = list.locator('li').first()
      await first.scrollIntoViewIfNeeded()
      await page.waitForFunction(() => document.querySelectorAll('[data-morph-key]').length === 3)
      assert.equal(await list.getAttribute('data-view'), 'list')
      const cover = first.locator('[data-morph-cover]')
      await inspectToggle(page,'.card-header:has(.layout-switch)','banner',h5)
      const width = (await cover.boundingBox()).width
      await page.getByRole('button', { name: '切换到网格视图' }).click()
      await page.waitForFunction(() => document.querySelector('[data-morph-cover]').getAnimations().length > 0)
      await page.getByRole('button', { name: '切换到列表视图' }).click()
      await page.getByRole('button', { name: '切换到网格视图' }).click()
      await page.waitForFunction(() => {
        const el = document.querySelector('[data-view="grid"]')
        return el && !el.getAnimations({ subtree: true }).length
      })
      assert.ok((await cover.boundingBox()).width > width)
      assert.deepEqual(await list.locator('li').evaluateAll(rows => rows.map(row => row.dataset.morphKey)), ['1','2','3'])
      assert.ok(await list.evaluate(el => el.scrollWidth <= el.clientWidth + 1))
      await first.getByRole('button', { name: '编辑' }).click()
      await page.getByRole('dialog', { name: '编辑' }).waitFor()
      assert.equal(bannerReads, 1)
      await assertResolvedComponents(page)
      assert.deepEqual([...issues], [])
      console.log('pass: ' + shell + ' navigation, save/reload, banner flight, interruption, edit')
    } finally { await ctx.close() }

    let settingsRequests = 0
    const denied = await session(browser, { h5, scenario: 'feature-denied', override({ pathname }) {
      if (pathname === '/admin/player-layout') settingsRequests++
    } })
    try {
      await denied.page.goto(origin + prefix + '/system/player-layout')
      await denied.page.waitForURL(origin + prefix + '/403')
      assert.equal(settingsRequests, 0)
      assert.deepEqual([...denied.issues], [])
      console.log('pass: ' + shell + ' unlicensed direct navigation denied')
    } finally { await denied.ctx.close() }
  }
} finally { await browser?.close(); await stop() }
