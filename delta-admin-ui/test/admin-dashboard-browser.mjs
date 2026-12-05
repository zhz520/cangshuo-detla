// Local built SPA, real controls; only API reads/data and WebSockets are isolated.
// node test/admin-dashboard-browser.mjs [dist] (same browser environment as admin-routes-browser).
import assert from 'node:assert/strict'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { assertResolvedComponents, ok, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'
import { dashboardRead, entryReady } from './dashboard-entry-fixture.mjs'

const dist = path.resolve(process.argv[2] || fileURLToPath(new URL('../dist', import.meta.url)))
const mod = process.env.QA_PLAYWRIGHT_MODULE || process.env.PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(mod) ? pathToFileURL(mod).href : mod)
const browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
const skins = new Set()
const partners = [{ id: 901, nickname: '筛选伙伴甲', status: 'ACTIVE' }, { id: 902, nickname: '筛选伙伴乙', status: 'FROZEN' }]
const surface = page => page.evaluate(() => getComputedStyle(document.documentElement).getPropertyValue('--app-surface').trim())

async function journey(h5, theme, encoding) {
  const prefix = h5 ? '/h5' : ''
  const calls = [], writes = [], assets = new Map()
  let release
  const gate = new Promise(resolve => { release = resolve })
  const { ctx, page, issues } = await session(browser, { h5, theme, override: async input => {
    const { pathname, method, req } = input, query = new URL(req.url()).searchParams
    if (method !== 'GET') writes.push(method + ' ' + pathname)
    if (pathname === '/cs/analytics/players' || pathname === '/admin/player/list') calls.push(Object.fromEntries(query))
    if (pathname === '/admin/player/list') {
      await gate // Only the post-navigation read is held, to exercise the visible first-read skeleton.
      const rows = partners.filter(r => (!query.get('status') || query.get('status') === r.status) &&
        r.nickname.includes(query.get('keyword') || ''))
      return ok({ records: rows, total: rows.length })
    }
    return dashboardRead(input)
  } })
  page.on('response', res => {
    const file = new URL(res.url()).pathname
    if (/^\/assets\/.*\.(?:js|css)$/.test(file)) assets.set(file, res.headers()['content-encoding'] || 'identity')
  })
  try {
    await page.goto(origin + (prefix || '/'), { waitUntil: 'networkidle' })
    await entryReady(page, { auth: 'admin', h5, theme })
    await page.waitForLoadState('networkidle')
    const cold = new Set(assets.keys())
    if (!h5) skins.add(await surface(page)) // H5 local skins are measured in h5-v4-browser.
    if (!h5) {
      const trend = page.getByRole('table', { name: '访问与订单趋势' })
      assert.equal(await trend.locator('tbody tr').count(), 7)
      const seven = page.getByRole('radio', { name: '近 7 天' })
      await seven.focus(); await page.keyboard.press('ArrowRight')
      await trend.getByText('2026-06-01', { exact: true }).waitFor()
      assert.equal(await trend.locator('tbody tr').count(), 30)
      assert.ok(await page.getByRole('radio', { name: '近 30 天' }).isChecked())
      await page.keyboard.press('ArrowLeft')
      assert.ok(await seven.isChecked())
      assert.equal(await trend.locator('tbody tr').count(), 7)
      await page.getByRole('table', { name: '收入排行 TOP10' }).getByText('¥106.00').waitFor()
      await page.getByRole('table', { name: '评分分布' }).getByText('5★').waitFor()
    }

    const presence = page.locator(h5 ? '.presence-line' : '.presence-row')
    await presence.getByRole('button', { name: /在线打手/ }).click()
    const online = page.getByRole('dialog', { name: '在线打手' })
    await online.getByText('ONLINE-伙伴-1', { exact: true }).waitFor()
    await (h5 ? online.getByRole('button', { name: '下一页' }) : online.locator('.btn-next')).click()
    await online.getByText('ONLINE-伙伴-21', { exact: true }).waitFor()
    const keyword = online.getByPlaceholder('搜索昵称或打手 ID')
    await keyword.fill('伙伴-37'); await keyword.press('Enter')
    await online.getByText('ONLINE-伙伴-21', { exact: true }).waitFor({ state: 'detached' })
    await online.getByText('ONLINE-伙伴-37', { exact: true }).waitFor()
    assert.deepEqual(calls.at(-1), { scope: 'ONLINE', page: '1', pageSize: '20', keyword: '伙伴-37' })
    await assertResolvedComponents(page)
    await page.keyboard.press('Escape'); await online.waitFor({ state: 'hidden' })
    await presence.getByRole('button', { name: /冻结打手/ }).click()
    const frozen = page.getByRole('dialog', { name: '冻结打手' })
    await frozen.getByText('FROZEN-伙伴-1', { exact: true }).waitFor()
    assert.equal(await frozen.getByPlaceholder('搜索昵称或打手 ID').inputValue(), '')
    await page.keyboard.press('Escape'); await frozen.waitFor({ state: 'hidden' })

    if (h5) {
      await page.locator('.h5-bottom-nav').getByRole('button', { name: '我的' }).click()
      await page.getByRole('button', { name: /编辑资料/ }).click()
    } else {
      await page.locator('.user-info').hover()
      await page.getByRole('menuitem', { name: '编辑资料' }).click()
    }
    const profile = page.getByRole('dialog', { name: '编辑资料' })
    await profile.getByPlaceholder('请输入昵称').waitFor()
    await page.waitForFunction(() => document.querySelector('input[placeholder="请输入昵称"]')?.value === '合成测试工作人员')
    await profile.getByRole('button', { name: '取消' }).click()
    await profile.waitFor({ state: 'hidden' })

    if (h5) {
      await page.locator('.h5-bottom-nav').getByRole('button', { name: '工作台' }).click()
      await page.getByRole('link', { name: '全部功能', exact: true }).first().click()
      await page.waitForURL(origin + '/h5/modules')
      const go = page.getByRole('link', { name: '打手管理', exact: true })
      await go.locator('svg').waitFor()
      await go.click()
    } else {
      const nav = page.getByRole('navigation', { name: '主导航' })
      await nav.locator('.el-sub-menu__title').filter({ hasText: '打手与审核' }).click()
      await nav.getByRole('menuitem', { name: '打手管理', exact: true }).click()
    }
    await page.waitForURL(origin + prefix + '/player')
    const players = page.locator('.page-container').filter({ has: page.getByRole('search', { name: '打手筛选' }) })
    const skeleton = players.getByRole('status', { name: '正在加载打手列表', exact: true })
    const table = players.locator('.el-table').first()
    await skeleton.waitFor({ state: 'visible' })
    await table.waitFor({ state: 'attached' })
    assert.equal(await table.isVisible(), false, 'first read keeps the mounted player table hidden')
    release()
    await table.waitFor({ state: 'visible' })
    await skeleton.waitFor({ state: 'hidden' })
    await table.getByText('筛选伙伴甲', { exact: true }).waitFor()
    const form = page.locator('.search-form')
    await form.locator('.el-select__wrapper').click()
    await page.getByRole('option', { name: '已冻结', exact: true }).click()
    await form.getByPlaceholder('搜索打手').fill('伙伴乙')
    await form.getByRole('button', { name: '查询' }).click()
    await table.getByText('筛选伙伴甲', { exact: true }).waitFor({ state: 'detached' })
    assert.equal(calls.at(-1).status, 'FROZEN'); assert.equal(calls.at(-1).keyword, '伙伴乙')
    await table.getByRole('button', { name: /更多/ }).click()
    await page.getByRole('menuitem', { name: '编辑', exact: true }).click()
    const edit = page.getByRole('dialog', { name: '编辑打手信息' })
    assert.equal(await edit.getByPlaceholder('请输入昵称').inputValue(), '筛选伙伴乙')
    await edit.getByPlaceholder('请输入昵称').fill('不保存的草稿')
    await assertResolvedComponents(page)
    await edit.getByRole('button', { name: '取消' }).click()
    await edit.waitFor({ state: 'hidden' })
    await table.getByRole('button', { name: /更多/ }).click()
    await page.getByRole('menuitem', { name: '解冻', exact: true }).click()
    const confirm = page.locator('.el-message-box')
    await confirm.getByText('解冻打手', { exact: true }).waitFor()
    await confirm.getByRole('button', { name: '取消' }).click()
    await confirm.waitFor({ state: 'hidden' })
    await form.getByRole('button', { name: '重置' }).click()
    await table.getByText('筛选伙伴甲', { exact: true }).waitFor()

    await page.goBack()
    if (h5) {
      await page.waitForURL(origin + '/h5/modules')
      await page.getByRole('link', { name: '打手管理', exact: true }).waitFor()
      await page.goBack()
    }
    await page.waitForURL(origin + prefix + '/dashboard')
    await entryReady(page, { auth: 'admin', h5, theme })
    if (!h5 && theme === 'default') {
      await page.setViewportSize({ width: 390, height: 844 })
      await page.getByRole('button', { name: '打开导航' }).click()
      await page.locator('.compact-navigation-drawer .layout-menu').waitFor()
      await page.keyboard.press('Escape')
      await page.locator('.compact-navigation-drawer').waitFor({ state: 'hidden' })
      assert.equal(await page.locator('.overview-grid').first().evaluate(el => getComputedStyle(el).gridTemplateColumns.split(' ').length), 2)
      assert.equal(await page.locator('.trend-card tbody tr').first().evaluate(el => getComputedStyle(el).display), 'grid')
    }
    const extra = [...assets].filter(([file]) => !cold.has(file))
    assert.ok(extra.some(([f]) => f.endsWith('.js')) && extra.some(([f]) => f.endsWith('.css')))
    assert.ok(extra.every(([, enc]) => enc === encoding))
    assert.deepEqual([...issues], []); assert.deepEqual(writes, [])
    console.log('PASS %s %s: drilldown/search/page, account, player filter/edit/cancel, back, SVG/directive; %d interaction assets (%s)',
      h5 ? '/h5' : 'PC', theme, extra.length, encoding)
  } finally { release(); await ctx.close() }
}

async function changeSkins() {
  let active = 'default'
  const themes = ['default', 'dark', 'neumorphism'], changes = []
  const settings = () => ({ activeTheme: active, themes: themes.map(id => ({
    id, name: '测试主题 ' + id, active: id === active, entitled: true, enabled: true, purchased: true
  })) })
  const { ctx, page, issues } = await session(browser, { override: ({ method, pathname, req }) => {
    if (pathname === '/admin/platform/themes/active' && method === 'PUT') {
      const id = req.postDataJSON().themeId
      assert.ok(themes.includes(id))
      changes.push(id); active = id; return ok(settings())
    }
    if (method !== 'GET') return
    if (pathname === '/admin/platform/themes') return ok(settings())
    if (pathname === '/system/config/theme') return ok({ id: active })
  } })
  try {
    await page.goto(origin + '/platform/themes', { waitUntil: 'networkidle' })
    const initial = await surface(page), applied = new Set([initial])
    for (const id of ['dark', 'neumorphism', 'default']) {
      const card = page.locator('.theme-card').filter({ has: page.getByRole('heading', { name: '测试主题 ' + id, exact: true }) })
      await card.getByRole('button', { name: '启用此主题' }).click()
      await page.waitForFunction(theme => (document.documentElement.dataset.theme || 'default') === theme, id)
      await card.getByText('当前使用', { exact: true }).waitFor()
      applied.add(await surface(page))
    }
    assert.deepEqual(changes, ['dark', 'neumorphism', 'default'])
    assert.equal(applied.size, 3); assert.equal(await surface(page), initial)
    await page.reload({ waitUntil: 'networkidle' })
    await page.locator('.theme-card.active').getByRole('heading', { name: '测试主题 default' }).waitFor()
    assert.deepEqual([...issues], [])
    console.log('PASS theme controls: default → dark → neumorphism → default + reload; three computed surfaces, fixture-local preferences only')
  } finally { await ctx.close() }
}

try {
  for (const [theme, encoding] of [['default', 'identity'], ['dark', 'gzip'], ['neumorphism', 'br']]) {
    const close = await serveDist(dist, { encoding })
    try {
      for (const h5 of [false, true]) await journey(h5, theme, encoding)
      if (theme === 'default') await changeSkins()
    }
    finally { await close() }
  }
  assert.equal(skins.size, 3, 'the three themes must actually apply distinct surface colors')
} finally { await browser.close() }
