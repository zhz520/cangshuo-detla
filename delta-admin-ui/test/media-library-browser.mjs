import { inspectToggle } from './layout-toggle-proof.mjs'
// Local built app only. Every API response is synthetic and off-origin requests are blocked.
import assert from 'node:assert/strict'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { chromium } from '../../delta-h5/node_modules/playwright/index.mjs'
import { assertResolvedComponents, expectShellTheme, ok, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'

const [dist] = process.argv.slice(2)
assert.ok(dist, 'usage: node test/media-library-browser.mjs <local-dist>')
const stop = await serveDist(path.resolve(dist))
let browser
const pc = '/system/media'
const mobile = '/h5/system/media'
const api = '/admin/media'
const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aVuUAAAAASUVORK5CYII=', 'base64')
const seed = (id, name, pinned = false) => {
  const path = '/file/alpha/2026/12/03/a39de17a-' + id.toString(16).padStart(24, '0') + '.png'
  return { id, path, name, pinned, width: 1, height: 1, sizeBytes: png.length, mime: 'image/png',
    createdAt: '2026-12-03T18:00:00', updatedAt: '2026-12-03T18:00:00', previewUrl: path + '?v=original',
    compressAllowed: id !== 2, source: [2, 6].includes(id) ? 'HISTORICAL' : 'MANAGED', retention: 'GRACE_PERIOD' }
}
async function imageRoutes(ctx) {
  await ctx.route(origin + '/file/**', async route => {
    assert.equal(new URL(route.request().url()).origin, origin)
    await route.fulfill({ status: 200, contentType: 'image/png', body: png })
  })
}
function waitForList(page, filter = () => true) {
  return page.waitForResponse(response => {
    const url = new URL(response.url())
    return url.pathname === '/api' + api && filter(url.searchParams)
  })
}
function fixture(readOnly = false) {
  const writes = []
  let failRead = false
  let failCompression = false
  let job, polls = 0, inventoryRuns = 0, nextUpload = 30
  let rows = [seed(1, '引用中的图片'), seed(2, '扫描中的图片'), seed(3, '可处理的图片'),
    seed(5, '批量引用'), seed(6, '批量未知'), seed(7, '可直接删除'), seed(8, '单项可删除')]
  const reference = { table: 'sys_banner', column: 'image_url' }
  const referenced = { status: 'REFERENCED', referenceCount: 2, references: [reference], complete: true }
  const unknown = { status: 'UNKNOWN', referenceCount: 1, references: [reference], complete: false }
  return {
    writes, setFailRead: value => { failRead = value }, setFailCompression: value => { failCompression = value },
    override({ pathname, method, req }) {
      if (!pathname.startsWith(api)) return
      if (pathname === api && method === 'GET') {
        if (failRead) return { status: 503, body: { code: 503, msg: '本地模拟读取失败' } }
        const query = new URL(req.url()).searchParams
        assert.ok(['24', '60', '120'].includes(query.get('size')))
        const keyword = query.get('keyword') || ''
        let visible = rows.filter(row => row.name.includes(keyword))
        if (query.has('pinned')) visible = visible.filter(row => String(row.pinned) === query.get('pinned'))
        if (keyword === '分页') visible = [seed(query.get('page') === '1' ? 17 : 18, '分页 ' + query.get('page'))]
        if (keyword === '上限') visible = Array.from({ length: 24 }, (_, i) => seed(i + 100, '上限 ' + i))
        return ok({ records: visible, total: keyword === '分页' ? 25 : visible.length,
          page: Number(query.get('page')), size: Number(query.get('size')), readOnly, deletionEnabled: !readOnly,
          summary: { totalCount: rows.length, totalBytes: rows.reduce((n, row) => n + row.sizeBytes, 0) } })
      }
      if (method === 'GET' && pathname === api + '/1/references') {
        return ok({ ...referenced, deleteAllowed: false, reason: 'REFERENCES_FOUND' })
      }
      if (method === 'GET' && pathname === api + '/2/references') {
        return ok({ ...unknown, deleteAllowed: false, reason: 'SCAN_INCOMPLETE' })
      }
      if (method === 'GET' && pathname === api + '/3/references') {
        return ok({ status: 'UNKNOWN', references: [], deleteAllowed: false, reason: 'COVERAGE_UNPROVEN' })
      }
      if (method === 'GET' && pathname === api + '/maintenance/status') {
        if (!job) return ok(null)
        if (job.status === 'RUNNING' && ++polls >= 2 && (job.action !== 'compress' || job.selected)) {
          if (job.action === 'inventory') rows.push(seed(9, '磁盘同步图片'))
          if (job.action === 'cleanup') rows = rows.filter(row => row.id !== 9)
          job = { ...job, status: 'DONE', scanned: job.total, percent: 100, compressed: job.selected ? 1 : 0,
            indexed: job.action === 'inventory' ? 121 : 0, deleted: job.action === 'cleanup' ? 1 : 0,
            skipped: job.action === 'cleanup' ? 2 : job.selected ? 1 : 0, freedBytes: job.action === 'cleanup' ? 1024 : 0 }
        }
        return ok(job)
      }
      writes.push([method, pathname])
      assert.equal(readOnly, false, 'no demo writes')
      if (method === 'DELETE' && /^\/admin\/media\/[128]$/.test(pathname)) {
        const id = Number(pathname.split('/').at(-1))
        const force = new URL(req.url()).searchParams.get('force')
        if (id === 2 || id === 1 && force !== 'true') {
          assert.equal(force, null)
          return { status: 409, body: { code: 409, msg: '拒绝删除', data: id === 1 ? referenced : unknown } }
        }
        assert.equal(force, id === 1 ? 'true' : null)
        rows = rows.filter(row => row.id !== id)
        return ok({ status: 'DELETED' })
      }
      if (method === 'POST' && pathname === api + '/delete-batch') {
        const { ids, force } = req.postDataJSON()
        assert.deepEqual(ids, force ? [5] : [5, 6, 7])
        rows = rows.filter(row => row.id !== (force ? 5 : 7))
        return ok(force ? { deleted: [5], blocked: [] } : { deleted: [7], blocked: [
          { id: 5, reason: 'REFERENCED', ...referenced }, { id: 6, reason: 'REFERENCED', ...unknown }
        ] })
      }
      if (method === 'POST' && pathname.startsWith(api + '/maintenance/')) {
        assert.match(req.headers()['content-type'], /^application\/json\b/)
        const payload = req.postDataJSON()
        assert.deepEqual(payload, payload.ids ? { ids: payload.ids } : {})
        const action = pathname.split('/').at(-1)
        if (action === 'stop') {
          assert.equal(pathname, api + '/maintenance/' + job.id + '/stop')
          job = { ...job, status: 'STOPPED' }
        } else {
          polls = 0
          if (action === 'inventory') assert.equal(++inventoryRuns, 1)
          const ids = payload.ids
          if (ids) assert.deepEqual([...ids].sort(), [1, 3])
          job = { id: ids ? 'selected' : action, action, selected: !!ids, status: 'RUNNING',
            total: ids?.length ?? (action === 'inventory' ? 121 : 3), scanned: 0, indexed: 0, compressed: 0, deleted: 0, skipped: 0, freedBytes: 0, percent: 0 }
        }
        return ok(job)
      }
      if (pathname === api + '/upload' && method === 'POST') {
        assert.match(req.headers()['content-type'], /^multipart\/form-data;/)
        const body = req.postDataBuffer().toString('latin1')
        assert.match(body, /name="pinned"\r\n\r\ntrue/)
        const name = body.match(/name="file"; filename="([^"]+)"/)?.[1]
        assert.ok(['local.png', 'second.png'].includes(name))
        const row = seed(name === 'local.png' ? 4 : nextUpload++, name, true)
        rows = [row, ...rows]
        return ok(row)
      }
      if (pathname === api + '/3/compress' && method === 'POST') {
        const index = rows.findIndex(row => row.id === 3)
        rows[index] = { ...rows[index], previewUrl: rows[index].path + '?v=compressed' }
        return ok({ asset: rows[index], changed: true, reason: 'COMPRESSED' })
      }
      if (pathname === api + '/3/replace' && method === 'POST') {
        assert.match(req.headers()['content-type'], /^multipart\/form-data;/)
        assert.match(req.postDataBuffer().toString('latin1'), /name="file"; filename="local.png"/)
        const index = rows.findIndex(row => row.id === 3)
        rows[index] = { ...rows[index], previewUrl: rows[index].path + '?v=replaced' }
        return ok(rows[index])
      }
      if (pathname === api + '/3/pin' && method === 'PATCH') {
        const row = rows.find(row => row.id === 3)
        row.pinned = req.postDataJSON().pinned
        return ok(row)
      }
      if (pathname === api + '/4/name' && method === 'PATCH') {
        const { name } = req.postDataJSON()
        if (name === '无法保存') return { status: 409, body: { code: 409, msg: '无法保存显示名称' } }
        assert.equal(name, '已编辑显示名')
        const row = rows.find(item => item.id === 4)
        row.name = name
        return ok(row)
      }
      if (pathname === api + '/1/compress' && method === 'POST') return failCompression
        ? { status: 503, body: { code: 503, msg: '无法核对压缩结果' } }
        : ok({ asset: rows.find(row => row.id === 1), changed: false, reason: 'ANIMATED_OR_GIF' })
      if (pathname === api + '/6/compress' && method === 'POST') {
        assert.match(req.headers()['content-type'], /^application\/json\b/)
        assert.deepEqual(req.postDataJSON(), {})
        return ok({ asset: rows.find(row => row.id === 6), changed: false, reason: 'WITHIN_LIMIT' })
      }
      throw new Error('unexpected media request: ' + method + ' ' + pathname)
    }
  }
}
const tile = (page, name) => page.getByRole('list', { name: '图片列表' }).locator(':scope > li').filter({ hasText: name })
const file = { name: 'local.png', mimeType: 'image/png', buffer: png }
const button = (host, name) => host.getByRole('button', { name, exact: true })
async function filters(page, keyword) {
  const changed = waitForList(page, params => (params.get('keyword') || '') === keyword)
  await page.getByRole('searchbox', { name: '搜索图片' }).fill(keyword)
  await button(page, '搜索').click()
  await changed
}

try {
  const playwrightModule = process.env.QA_PLAYWRIGHT_MODULE
  const browserType = playwrightModule
    ? (await import(path.isAbsolute(playwrightModule) ? pathToFileURL(playwrightModule).href : playwrightModule)).chromium
    : chromium
  browser = await browserType.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  for (const h5 of [false, true]) for (const theme of ['default', 'dark', 'neumorphism']) {
    const media = fixture()
    const { page, ctx, issues } = await session(browser, { h5, theme, reduced: true, override: media.override })
    const label = (h5 ? 'H5' : 'PC') + '/' + theme
    try {
      await imageRoutes(ctx)
      if (h5 && theme === 'default') await page.setViewportSize({ width: 390, height: 844 })
      if (h5 && theme === 'dark') await page.setViewportSize({ width: 812, height: 375 })
      if (h5) {
        await page.goto(origin + '/h5/modules')
        await page.getByRole('link', { name: '媒体库', exact: true }).click()
      } else {
        await page.goto(origin + '/dashboard')
        await page.getByText('内容与活动', { exact: true }).click()
        await page.getByRole('menuitem', { name: '媒体库', exact: true }).click()
      }
      await page.waitForURL(origin + (h5 ? mobile : pc))
      await expectShellTheme(page, h5, theme)
      const root = page.getByRole('region', { name: '媒体库' })
      await root.getByRole('button', { name: '预览 引用中的图片' }).waitFor()
      await root.getByText('7 张', { exact: true }).waitFor()
      await page.locator('.media-thumbnail img').first().evaluate(image => image.decode())
      assert.ok(await root.evaluate(el => el.scrollWidth <= el.clientWidth + 1 && document.documentElement.scrollWidth <= innerWidth + 1), label)
      if (h5) assert.ok((await button(root, '上传图片').boundingBox()).height >= 44, label)
      await assertResolvedComponents(page)
      if(theme==='default')await inspectToggle(page,'.media-filters','media',h5)
      const gallery = root.getByRole('list', { name: '图片列表' })
      const cards = gallery.locator(':scope > li')
      const keys = await cards.evaluateAll(items => items.map(item => item.dataset.morphKey))
      assert.equal(new Set(keys).size, keys.length)
      assert.equal(await gallery.locator('[data-morph-cover]').count(), keys.length)
      const selected = root.getByRole('checkbox', { name: '选择 可处理的图片', exact: true })
      await selected.check()
      const beforeWidth = (await gallery.locator('[data-morph-cover]').first().boundingBox()).width
      await button(root, '切换到列表视图').click()
      assert.equal(await gallery.getAttribute('data-view'), 'list')
      assert.equal(await button(root, '切换到网格视图').getAttribute('data-mode'), 'list')
      assert.ok((await gallery.locator('[data-morph-cover]').first().boundingBox()).width < beforeWidth)
      assert.ok(await root.evaluate(el => el.scrollWidth <= el.clientWidth + 1))
      assert.ok(await selected.isChecked())
      assert.deepEqual(await cards.evaluateAll(items => items.map(item => item.dataset.morphKey)), keys)
      await button(root, '切换到网格视图').focus()
      await page.keyboard.press('Space')
      assert.equal(await gallery.getAttribute('data-view'), 'grid')
      assert.ok(await selected.isChecked())
      await selected.uncheck()
      if (theme === 'default') {
        const sorted = waitForList(page, params => params.get('sort') === 'size_desc')
        await root.getByLabel('排序').selectOption('size_desc')
        await sorted
        await root.getByText('上传日期', { exact: true }).click()
        await root.getByLabel('开始日期').fill('2026-12-01')
        await root.getByLabel('结束日期').fill('2026-12-03')
        const dated = waitForList(page, params => params.get('createdFrom') === '2026-12-01' && params.get('createdTo') === '2026-12-03')
        await button(root, '搜索').click()
        await dated
        await root.getByText('上传日期', { exact: true }).click()
        await ctx.grantPermissions(['clipboard-read', 'clipboard-write'], { origin })
        const editable = () => tile(page, '可处理的图片')
        await button(editable(), '复制链接').click()
        assert.equal(await page.evaluate(() => navigator.clipboard.readText()), origin + seed(3, '').path)
        const original = await editable().locator('img').getAttribute('src')
        await button(editable(), '压缩').click()
        let modal = page.getByRole('dialog', { name: '压缩图片' })
        await modal.getByText(/外部 CDN 和浏览器缓存不一定立即刷新/).waitFor()
        await button(modal, '确认压缩').click()
        modal = page.getByRole('dialog', { name: '处理结果' })
        await modal.getByText('已压缩 1 张，跳过 0 张，失败 0 张').waitFor()
        await button(modal, '关闭').click()
        await page.waitForFunction(previous => [...document.querySelectorAll('.media-thumbnail img')]
          .some(img => img.getAttribute('src')?.includes('v=compressed') && img.getAttribute('src') !== previous), original)
        await button(editable(), '替换').click()
        modal = page.getByRole('dialog', { name: '替换图片' })
        await modal.getByText(/外部 CDN 和浏览器缓存不一定立即刷新/).waitFor()
        const replacement = modal.getByLabel('选择图片')
        assert.equal(await replacement.getAttribute('accept'), '.png')
        await replacement.setInputFiles({ ...file, name: 'wrong.jpg' })
        assert.equal(await button(modal, '确认替换').isDisabled(), true)
        await replacement.setInputFiles(file)
        await button(modal, '确认替换').click()
        await page.waitForFunction(() => [...document.querySelectorAll('.media-thumbnail img')]
          .some(img => img.getAttribute('src')?.includes('v=replaced')))
        await button(editable(), '复制链接').click()
        assert.equal(await page.evaluate(() => navigator.clipboard.readText()), origin + seed(3, '').path)
        await button(editable(), '预览 可处理的图片').click()
        modal = page.getByRole('dialog', { name: '图片预览' })
        assert.match(await modal.getByRole('img', { name: '可处理的图片' }).getAttribute('src'), /\?v=replaced/)
        await button(modal, '关闭').click()

        await button(editable(), '保留').click()
        await button(page.getByRole('dialog', { name: '设置保留' }), '确认保留').click()
        await editable().getByText('已保留', { exact: true }).waitFor()
        const filtered = waitForList(page, params => params.get('pinned') === 'true')
        await root.getByLabel('保留状态').selectOption('true')
        await filtered
        await tile(page, '引用中的图片').waitFor({ state: 'detached' })
        await root.getByLabel('保留状态').selectOption('')
        await button(tile(page, '引用中的图片'), '复制链接').waitFor()

        await button(root, '上传图片').click()
        modal = page.getByRole('dialog', { name: '上传图片' })
        await modal.getByLabel('选择图片').setInputFiles([file, { ...file, name: 'second.png' }, { ...file, name: 'unsupported.txt' }])
        await modal.getByLabel('锁定保留').check()
        await button(modal, '上传').click()
        modal = page.getByRole('dialog', { name: '处理结果' })
        await modal.getByText('上传成功 2 张，失败 1 张').waitFor()
        await button(modal, '关闭').click()
        await tile(page, 'second.png').getByText('已保留', { exact: true }).waitFor()
        await tile(page, 'local.png').getByText('已保留', { exact: true }).waitFor()
        await button(tile(page, 'local.png'), '复制链接').waitFor()
        await button(tile(page, 'local.png'), '改名').click()
        modal = page.getByRole('dialog', { name: '修改显示名称' })
        const nameInput = modal.getByRole('textbox', { name: '显示名称' })
        assert.equal(await nameInput.inputValue(), 'local.png')
        assert.equal(await button(modal, '保存').isDisabled(), true)
        await nameInput.fill(' ')
        assert.equal(await button(modal, '保存').isDisabled(), true)
        await nameInput.fill('字'.repeat(201))
        await modal.getByRole('alert').filter({ hasText: '最多 200 字' }).waitFor()
        assert.equal(await button(modal, '保存').isDisabled(), true)
        await nameInput.fill('folder/name.png')
        assert.equal(await button(modal, '保存').isDisabled(), true)
        await nameInput.fill('无法保存')
        await button(modal, '保存').click()
        await modal.getByRole('alert').filter({ hasText: '无法保存显示名称' }).waitFor()
        await nameInput.fill('  已编辑显示名  ')
        await button(modal, '保存').click()
        await button(tile(page, '已编辑显示名'), '复制链接').click()
        assert.equal(await page.evaluate(() => navigator.clipboard.readText()), origin + seed(4, '').path)

        await filters(page, '分页')
        await button(tile(page, '分页 1'), '复制链接').waitFor()
        let changed = waitForList(page, params => params.get('page') === '2')
        await button(root, '下一页').click()
        await changed
        await button(tile(page, '分页 2'), '复制链接').waitFor()
        await filters(page, '不存在的图')
        await root.getByText('未找到图片').waitFor()
        await filters(page, '')
        await button(editable(), '复制链接').waitFor()

        await root.getByRole('checkbox', { name: '选择 引用中的图片' }).check()
        await root.getByRole('checkbox', { name: '选择 可处理的图片' }).check()
        await root.getByRole('checkbox', { name: '选择 扫描中的图片' }).check()
        assert.equal(await button(tile(page, '扫描中的图片'), '压缩').count(), 0)
        await button(root, '批量压缩').click()
        await button(page.getByRole('dialog', { name: '压缩图片' }), '确认压缩').click()
        const bulkStatus = root.getByRole('region', { name: '媒体维护进度' })
        await bulkStatus.getByText(/压缩 1 · 删除 0 · 跳过 1/).waitFor()
        assert.deepEqual(media.writes.at(-1), ['POST', api + '/maintenance/compress'])

        media.setFailCompression(true)
        await button(tile(page, '引用中的图片'), '压缩').click()
        await button(page.getByRole('dialog', { name: '压缩图片' }), '确认压缩').click()
        modal = page.getByRole('dialog', { name: '处理结果' })
        await modal.getByText('无法核对压缩结果').waitFor()
        await button(modal, '关闭').click()

        for (const [name, reason] of [['引用中的图片', '检测到引用，普通删除将被拒绝'],
          ['扫描中的图片', '引用扫描未完成，已禁止删除'], ['可处理的图片', '尚无法确认全部引用，已禁止删除']]) {
          await button(tile(page, name), '查引用').click()
          modal = page.getByRole('dialog', { name: '图片引用' })
          await modal.getByText(reason).waitFor()
          if (name === '引用中的图片') await modal.getByText('sys_banner.image_url').waitFor()
          assert.equal(await modal.getByRole('button', { name: /删除|强制/ }).count(), 0)
          await button(modal, '关闭').click()
        }
        assert.equal(await button(tile(page, '扫描中的图片'), '替换').count(), 0)
        assert.equal(media.writes.length, 9)
        const historical = tile(page, '批量未知')
        assert.equal(await button(historical, '替换').count(), 0)
        await button(historical, '压缩').click()
        await button(page.getByRole('dialog', { name: '压缩图片' }), '确认压缩').click()
        modal = page.getByRole('dialog', { name: '处理结果' })
        await modal.getByText('已符合体积上限').waitFor()
        await button(modal, '关闭').click()
        assert.deepEqual(media.writes.at(-1), ['POST', api + '/6/compress'])

        const confirmDelete = async (name, expected) => {
          await button(tile(page, name), '删除').click()
          await button(page.getByRole('dialog', { name: '删除图片' }), '确认删除').click()
          const result = page.getByRole('dialog', { name: '删除结果' })
          await result.getByText(expected).waitFor()
          return result
        }
        modal = await confirmDelete('单项可删除', '已删除 1 张，未删除 0 张')
        await button(modal, '关闭').click()
        await tile(page, '单项可删除').waitFor({ state: 'detached' })
        modal = await confirmDelete('扫描中的图片', '已删除 0 张，未删除 1 张')
        await modal.getByText(/引用扫描未完成/).waitFor()
        assert.equal(await button(modal, '继续强制删除').count(), 0)
        await button(modal, '关闭').click()
        modal = await confirmDelete('引用中的图片', '已删除 0 张，未删除 1 张')
        await modal.getByText('sys_banner.image_url').waitFor()
        await button(modal, '继续强制删除').click()
        modal = page.getByRole('dialog', { name: '强制删除确认' })
        const forceInput = modal.getByRole('textbox', { name: '输入「强制删除」确认' })
        assert.equal(await button(modal, '确认强制删除').isDisabled(), true)
        await forceInput.fill('强制')
        assert.equal(await button(modal, '确认强制删除').isDisabled(), true)
        await forceInput.fill('强制删除')
        await button(modal, '确认强制删除').click()
        modal = page.getByRole('dialog', { name: '删除结果' })
        await modal.getByText('已删除 1 张，未删除 0 张').waitFor()
        await button(modal, '关闭').click()

        for (const name of ['批量引用', '批量未知', '可直接删除']) await root.getByRole('checkbox', { name: '选择 ' + name }).check()
        await button(root, '批量删除').click()
        await button(page.getByRole('dialog', { name: '批量删除图片' }), '确认删除').click()
        modal = page.getByRole('dialog', { name: '删除结果' })
        await modal.getByText('已删除 1 张，未删除 2 张').waitFor()
        await button(modal, '继续强制删除').click()
        modal = page.getByRole('dialog', { name: '强制删除确认' })
        await modal.getByText('批量引用').waitFor()
        assert.equal(await modal.getByText('批量未知').count(), 0)
        await forceInput.fill('强制删除')
        await button(modal, '确认强制删除').click()
        modal = page.getByRole('dialog', { name: '删除结果' })
        await modal.getByText('已删除 1 张，未删除 0 张').waitFor()
        await button(modal, '关闭').click()
        await button(tile(page, '批量未知'), '删除').waitFor()
        const resized = waitForList(page, params => params.get('size') === '60')
        await root.getByLabel('每页张数').selectOption('60')
        await resized
        await filters(page, '上限')
        await root.getByRole('checkbox', { name: '选择本页图片' }).check()
        assert.equal(await button(root, '批量删除').isEnabled(), true)
        await filters(page, '')
        await button(editable(), '复制链接').waitFor()

        const maintenance = async (title, confirm) => {
          await button(root, title).click()
          await button(page.getByRole('dialog', { name: title }), confirm).click()
        }
        const status = root.getByRole('region', { name: '媒体维护进度' })
        await maintenance('同步磁盘', '开始同步')
        await status.getByText('已扫描 121 / 121 张 · 100%').waitFor()
        assert.equal(await button(root, '处理下一批').count(), 0)
        await tile(page, '磁盘同步图片').waitFor()
        await maintenance('一键全量压缩', '开始压缩')
        await status.getByText('一键全量压缩 · 运行中').waitFor()
        await button(status, '停止任务').click()
        await status.getByText('一键全量压缩 · 已停止').waitFor()
        await maintenance('清理无引用图片', '确认清理')
        await status.getByText(/删除 1 · 跳过 2 · 释放 1.0 KB/).waitFor()
        await tile(page, '磁盘同步图片').waitFor({ state: 'detached' })

        media.setFailRead(true)
        await filters(page, '')
        await root.getByRole('alert').filter({ hasText: '本地模拟读取失败' }).waitFor()
        await button(editable(), '复制链接').waitFor()
        media.setFailRead(false)
        await button(root, '重试').click()
        await root.getByRole('alert').waitFor({ state: 'detached' })
      }
      assert.deepEqual([...issues], [])
      console.log('pass: ' + label + (theme === 'default' ? ' full admin workflow' : ' navigation, skin and layout'))
    } finally { await ctx.close() }
  }
  for (const h5 of [false, true]) {
    const media = fixture(true)
    const { page, ctx, issues } = await session(browser, {
      h5,
      override: args => args.pathname === '/cs/permissions' && h5 ? ok(['*', 'demo.read']) : media.override(args)
    })
    try {
      await imageRoutes(ctx)
      await page.goto(origin + (h5 ? mobile : pc))
      const root = page.getByRole('region', { name: '媒体库' })
      await root.getByText('演示账号仅可查看').waitFor()
      await button(root, '切换到列表视图').click()
      await root.getByRole('list', { name: '图片列表' }).locator('[data-morph-cover]').first().scrollIntoViewIfNeeded()
      await root.getByRole('button', { name: '预览 引用中的图片' }).click()
      await page.getByRole('dialog', { name: '图片预览' }).waitFor()
      assert.equal(await root.getByRole('button', { name: /^(上传图片|替换|删除|批量删除|保留|取消保留|压缩|批量压缩|一键全量压缩|改名|同步磁盘|清理无引用图片)$/ }).count(), 0)
      assert.equal(await root.getByRole('checkbox').count(), 0)
      assert.deepEqual(media.writes, [])
      assert.deepEqual([...issues], [])
      console.log(`pass: ${h5 ? 'H5' : 'PC'} demo is read-only`)
    } finally { await ctx.close() }
  }
  for (const [auth, grants] of [['cs', ['*']], ['admin', ['order.read']]]) {
    for (const h5 of [false, true]) {
      let mediaRequests = 0
      const { page, ctx, issues } = await session(browser, {
        h5, auth,
        override({ pathname }) {
          if (pathname === '/cs/permissions') return ok(grants)
          if (pathname.startsWith('/admin/media')) mediaRequests++
        }
      })
      try {
        await page.goto(origin + (h5 ? '/h5/modules' : '/dashboard'))
        await page.getByRole('heading', { name: h5 ? '全部功能' : auth === 'cs' ? '客服工作台' : '管理员仪表盘', exact: true }).waitFor()
        assert.equal(await page.getByText('媒体库', { exact: true }).count(), 0)
        await page.goto(origin + (h5 ? mobile : pc))
        await page.waitForURL(origin + (h5 ? '/h5/403' : '/403'))
        assert.equal(mediaRequests, 0)
        assert.deepEqual([...issues], [])
        console.log(`pass: ${h5 ? 'H5' : 'PC'} rejects ${auth} (${grants.join(',')})`)
      } finally { await ctx.close() }
    }
  }
} finally {
  await browser?.close()
  await stop()
}
