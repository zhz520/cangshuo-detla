// Run against the local Vite build; all API calls, including writes, are intercepted.
import assert from 'node:assert/strict'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { assertResolvedComponents, ok, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'

const moduleId = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(moduleId) ? pathToFileURL(moduleId).href : moduleId)
const stop = await serveDist(path.resolve(process.argv[2] || fileURLToPath(new URL('../dist', import.meta.url))))
const prefix = '/admin/review'
const product = { id: 12, name: '合成商品' }
const player = { id: 24, nickname: '合成打手' }
const user = { id: 36, nickname: '合成会员' }
const fileUrl = index => `/file/2026/12/01/${String(index).padStart(32, 'a')}.png`
const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+j3X0AAAAASUVORK5CYII=', 'base64')
const pageData = records => ({ records, total: records.length, current: 1, size: 10 })

let browser
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  for (const role of ['admin', 'cs']) {
    const h5 = role === 'cs'
    const pathname = (h5 ? '/h5' : '') + '/order/reviews'
    const theme = h5 ? 'dark' : 'neumorphism'
    const legacy = { id: 91, orderId: 501, productId: product.id, productName: product.name, playerId: player.id,
      playerName: player.nickname, userId: user.id, userNickname: user.nickname, rating: 4, content: '合成历史评价',
      anonymous: false, createdAt: '2026-12-01T20:00:00', customerMembership: { name: '黄金会员', rank: 2 } }
    const rows = [{ ...legacy }], writes = [], queries = []
    let uploads = 0
    const { page, ctx, issues } = await session(browser, { h5, auth: role, theme, override: ({ pathname, method, req }) => {
      if (pathname === '/cs/permissions' && h5) return ok(['order.read', 'order.manage', 'player.manage', 'user.read'])
      if (method === 'GET' && pathname === '/cs/product/list') return ok(pageData([product]))
      if (method === 'GET' && pathname === '/cs/player/list') return ok(pageData([player]))
      if (method === 'GET' && pathname === '/cs/user/list') return ok(pageData([user]))
      if (method === 'GET' && pathname === `${prefix}/list`) {
        const query = Object.fromEntries(new URL(req.url()).searchParams)
        queries.push(query)
        return ok(pageData(rows.filter(row => !query.keyword || row.content.includes(query.keyword))))
      }
      if (method === 'POST' && pathname === '/common/file/upload') return ok(fileUrl(++uploads))
      if (method === 'POST' && pathname === prefix) {
        const body = req.postDataJSON()
        writes.push(['create', body])
        rows.unshift({ ...body, id: 92, productName: product.name, playerName: player.nickname, userNickname: user.nickname })
        return ok(null)
      }
      if (method === 'PUT' && pathname === `${prefix}/92`) {
        const body = req.postDataJSON(); writes.push(['edit', body]); Object.assign(rows[0], body); return ok(null)
      }
      if (method === 'DELETE' && pathname === `${prefix}/92`) { writes.push(['delete', 92]); rows.shift(); return ok(null) }
      if (method === 'POST' && pathname === `${prefix}/batch-delete`) { writes.push(['batch', req.postDataJSON()]); rows.length = 0; return ok(null) }
    } })
    try {
      await page.route(url => url.origin === origin && url.pathname.startsWith('/file/'),
        route => route.fulfill({ contentType: 'image/png', body: png }))
      await page.goto(origin + pathname)
      const item = h5 ? '.review-card' : '.el-table__row'
      const historic = page.locator(item).filter({ hasText: '合成历史评价' })
      await historic.getByText('黄金会员').waitFor()
      await historic.getByText('公开', { exact: true }).waitFor()
      if (h5) assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth), 'no page overflow on staff H5')

      const filters = page.locator('.review-filters')
      const filter = label => filters.locator('.el-form-item').filter({ has: page.getByText(label, { exact: true }) })
      await filter('匿名状态').locator('.el-select__wrapper').click()
      await page.getByRole('option', { name: '公开', exact: true }).click()
      await filter('关键词').getByRole('textbox').fill('历史')
      await filters.locator('input[type=datetime-local]').first().fill('2026-12-01T08:00')
      const queried = page.waitForResponse(res => res.url().includes('/admin/review/list?') && res.url().includes('anonymous=false'))
      await filters.getByRole('button', { name: '查询' }).click(); await queried
      assert.equal(queries.at(-1).keyword, '历史')
      assert.equal(queries.at(-1).startTime, '2026-12-01T08:00:00')
      await filters.getByRole('button', { name: '重置' }).click()

      await page.getByRole('button', { name: '新增评价' }).click()
      let editor = page.getByRole('dialog', { name: '新增评价' })
      const field = label => editor.locator('.el-form-item').filter({ has: page.getByText(label, { exact: true }) })
      async function select(label, option) {
        await field(label).locator('.el-select__wrapper').click()
        await page.getByRole('option', { name: option, exact: true }).click()
      }
      assert.equal(await editor.getByRole('checkbox', { name: '匿名发布' }).isChecked(), false)
      await select('商品', '合成商品 · #12')
      await select('打手', '合成打手 · #24')
      await select('关联客户', '合成会员 · #36')
      await select('评分', '5 星')
      await field('评价内容').getByRole('textbox').fill('合成新增评价')
      await editor.locator('input[type=datetime-local]').fill('2026-12-01T21:12:34')
      await editor.locator('input[type=file]').setInputFiles(['a.png', 'b.png'].map(name => ({ name, mimeType: 'image/png', buffer: png })))
      await editor.getByRole('button', { name: '移除第 2 张评价图片' }).waitFor()
      await editor.getByRole('button', { name: '保存评价' }).click()
      const created = page.locator(item).filter({ hasText: '合成新增评价' })
      await created.getByText('公开', { exact: true }).waitFor()
      assert.deepEqual(writes[0], ['create', { productId: '12', playerId: '24', userId: '36', displayNickname: null, rating: 5,
        content: '合成新增评价', images: JSON.stringify([fileUrl(1), fileUrl(2)]), anonymous: false, createdAt: '2026-12-01T21:12:34' }])

      await created.getByRole('button', { name: '查看 2 张评价图片' }).click()
      await page.locator('.el-image-viewer__wrapper').waitFor()
      await page.keyboard.press('Escape')
      await page.locator('.el-image-viewer__wrapper').waitFor({ state: 'hidden' })
      await created.getByRole('button', { name: '编辑', exact: true }).click()
      editor = page.getByRole('dialog', { name: '编辑评价' })
      await select('评分', '3 星')
      await editor.locator('label.el-checkbox').filter({ hasText: '匿名发布' }).click()
      assert.equal(await editor.getByRole('checkbox', { name: '匿名发布' }).isChecked(), true)
      await editor.getByRole('button', { name: '移除第 1 张评价图片' }).click()
      await editor.getByRole('button', { name: '保存评价' }).click()
      await created.getByText('匿名', { exact: true }).waitFor()
      assert.deepEqual(writes[1], ['edit', { ...writes[0][1], rating: 3, anonymous: true, images: JSON.stringify([fileUrl(2)]) }])
      await page.reload()
      await created.getByText('3 ★', { exact: true }).waitFor()

      await created.getByRole('button', { name: '删除', exact: true }).click()
      await page.getByRole('button', { name: '取消', exact: true }).click()
      assert.equal(writes.length, 2)
      await created.getByRole('button', { name: '删除', exact: true }).click()
      await page.getByRole('button', { name: '确认删除' }).click()
      await created.waitFor({ state: 'hidden' })
      assert.deepEqual(writes[2], ['delete', 92])
      await historic.locator('label.el-checkbox').click()
      await page.getByRole('button', { name: '删除所选' }).click()
      await page.getByRole('button', { name: '确认删除' }).click()
      await page.getByText('暂无评价', { exact: true }).waitFor()
      assert.deepEqual(writes[3], ['batch', { ids: [91] }])
      assert.equal(uploads, 2)
      await assertResolvedComponents(page)
      assert.deepEqual([...issues], [])
      console.log(`PASS ${role} ${pathname}: filter, upload 2 images, create, preview, edit, refresh, delete/cancel, batch delete`)
    } finally { await ctx.close() }
  }

  for (const auth of ['user', 'player']) {
    const { page, ctx, issues } = await session(browser, { auth, h5: true, override: ({ pathname }) => {
      assert.notEqual(pathname, `${prefix}/list`, 'non-staff must not fetch reviews')
    } })
    try {
      await page.goto(origin + '/h5/order/reviews')
      await page.waitForURL('**/h5/403')
      await page.getByRole('heading', { name: '403', exact: true }).waitFor()
      assert.deepEqual([...issues], [])
      console.log(`PASS ${auth}: staff review route denied before review API request`)
    } finally { await ctx.close() }
  }
} finally { await browser?.close(); await stop() }
