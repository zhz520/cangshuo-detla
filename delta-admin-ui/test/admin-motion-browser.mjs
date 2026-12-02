// Built SPA, loopback only. Run with the shared fixture's Playwright environment.
import assert from 'node:assert/strict'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { expectShellTheme, ok, origin, serveDist, session, assertResolvedComponents } from './admin-routes-browser-fixture.mjs'

const mod = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(mod) ? pathToFileURL(mod).href : mod)
const dist = path.resolve(process.argv[2] || 'dist')
const stop = await serveDist(dist)
const latch = () => { let release; const promise = new Promise(r => { release = r }); return { promise, release } }
let browser
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  for (const [h5, width, theme, reduced] of [[false, 1280, 'default', false], [false, 320, 'neumorphism', true], [false, 390, 'dark', false], [true, 320, 'dark', true], [true, 390, 'neumorphism', false]]) {
    const gates = [latch(), latch(), latch()], detail = latch(), list = latch(), sessionList = latch(), history = latch()
    let reads = 0
    const prefix = h5 ? '/h5' : ''
    const { page, ctx, issues } = await session(browser, { h5, theme, reduced, override: async ({ pathname }) => {
      if (pathname === '/admin/statistics/income-daily') {
        const n = reads++
        await gates[n]?.promise
        if (n === 1) return { status: 503, body: { code: 503, msg: '合成断网' } }
        return ok(n === 0 ? { list: [] } : { summary: { orderCount: 17 }, list: [{ statDate: '2026-11-30', orderCount: 17 }] })
      }
      if (pathname === '/product/list') await list.promise
      if (pathname === '/product/900001') await detail.promise
      if (pathname === '/cs/chat/sessions') {
        await sessionList.promise
        return ok({ records: [{ id: 75, targetName: '测试会话', status: 'OPEN', type: 'USER_CS' }] })
      }
      if (pathname === '/common/chat/message/list') { await history.promise; return ok({ records: [] }) }
      if (pathname === '/common/chat/message/read') return ok(null)
    } })
    await page.setViewportSize({ width, height: 844 })
    const pending = new Set()
    page.on('request', r => pending.add(r))
    for (const event of ['requestfinished','requestfailed']) page.on(event, r => pending.delete(r))
    const goto = p => page.goto(origin + prefix + p)
    const shape = s => page.locator(h5
      ? '.layout-page-frame .h5-page-skeleton[data-type="' + (s === 'stat' ? 'dashboard' : s) + '"]:visible'
      : '.layout-page-frame .read-skeleton[data-shape="' + s + '"]:visible')
    const assertLocal = async () => {
      const result = await page.evaluate(() => ({
        overflow: document.documentElement.scrollWidth > innerWidth,
        blocking: [...document.querySelectorAll('.el-loading-mask')].some(el => {
          const r = el.getBoundingClientRect()
          return el.classList.contains('is-fullscreen') || r.width >= innerWidth * .95 && r.height >= innerHeight * .95
        }),
        appBar: !!document.querySelector('.app-loading')
      }))
      if (result.appBar) console.error('progress', await page.locator('.app-loading').textContent(), [...pending].map(r => [r.method(), new URL(r.url()).pathname]))
      assert.deepEqual(result, { overflow: false, blocking: false, appBar: false }, 'read owns only its region')
    }
    try {
      await goto('/statistics/income-daily')
      await shape('stat').waitFor()
      await expectShellTheme(page, h5, theme)
      const query = page.getByRole('button', { name: '查询', exact: true })
      await query.click({ trial: true })
      await assertLocal()
      assert.equal(await shape('stat').locator('i').first().evaluate(el => getComputedStyle(el).backgroundColor !== 'rgba(0, 0, 0, 0)'), true)
      assert.equal(await shape('stat').locator(h5 ? '.h5-sk-card' : '.read-skeleton__parts').first().evaluate((el, h5) => getComputedStyle(el, h5 ? '::after' : null).animationName === 'none', h5), reduced)
      assert.equal(await page.locator('.summary-value').count(), 0, 'loading is not zero income')
      gates[0].release()
      await page.locator('.el-table__empty-text').first().waitFor()
      await query.click()
      await page.getByRole('status').filter({ hasText: '正在加载收益日报' }).waitFor()
      assert.ok(await page.locator('.summary-value').first().isVisible(), 'refresh keeps prior report')
      gates[1].release()
      const error = page.getByRole('alert').filter({ hasText: '收益日报加载失败' })
      await error.getByRole('button', { name: '重试' }).click()
      gates[2].release()
      await page.getByRole('row').filter({ hasText: '2026-11-30' }).waitFor()
      assert.equal(reads, 3)
      await goto('/product/list')
      await shape('list').waitFor()
      await page.getByPlaceholder(h5 ? '搜索商品名称' : '商品名称', {exact:true}).fill('仍可输入')
      await assertLocal()
      list.release()
      await page.getByRole('row').filter({ hasText: '合成测试服务' }).first().waitFor()
      await page.getByRole('button', { name: '编辑', exact: true }).first().click()
      await shape('detail').waitFor()
      assert.equal(await page.getByPlaceholder('请输入商品名称').count(), 0, 'no writable default form')
      await assertLocal()
      detail.release()
      await page.getByPlaceholder('请输入商品名称').waitFor()
      await page.goBack()
      await page.getByPlaceholder(h5 ? '搜索商品名称' : '商品名称', {exact:true}).waitFor()
      assert.equal(new URL(page.url()).pathname, prefix + '/product/list')
      await goto('/chat/routing')
      await page.getByRole('tab', { name: '客服组', exact: true }).click()
      const pane = page.getByRole('tabpanel', { name: '客服组' })
      assert.equal(await pane.evaluate(el => getComputedStyle(el).animationName === 'none'), reduced)
      await pane.getByRole('button', { name: '新建客服组' }).click()
      await page.getByRole('dialog').waitFor()
      await page.keyboard.press('Escape')
      await page.getByRole('dialog').waitFor({ state: 'hidden' })
      assert.equal(await page.getByRole('tab', { name: '客服组', exact: true }).getAttribute('aria-selected'), 'true')
      if (h5) {
        await page.locator('.h5-bottom-nav').getByRole('button', { name: '我的' }).click()
        await page.waitForURL(origin + '/h5/profile')
        await page.getByRole('button', { name: /主题外观/ }).click()
        const sheet = page.getByRole('dialog', { name: '主题外观' })
        await sheet.waitFor()
        await page.keyboard.press('Escape')
        await sheet.waitFor({ state: 'hidden' })
      }
      await goto('/chat/service')
      await shape('list').waitFor()
      await assertLocal()
      sessionList.release()
      await page.getByRole('button', { name: /测试会话/ }).click()
      await shape('chat').waitFor()
      await page.getByRole('textbox', { name: '回复内容' }).fill('草稿')
      await assertLocal()
      history.release()
      await page.getByText('暂无消息', { exact: true }).last().waitFor()
      assert.equal(await page.getByRole('textbox', { name: '回复内容' }).inputValue(), '草稿')
      await assertResolvedComponents(page)
      assert.deepEqual([...issues], [])
      console.log('PASS', prefix || 'PC', width, theme, reduced ? 'reduced' : 'motion', 'stat slow/empty/error/retry/data; list/detail/back; tab/dialog; chat panes', h5 ? 'theme sheet' : '')
    } catch (error) {
      console.error({ width, theme, path: new URL(page.url()).pathname, issues: [...issues] })
      throw error
    } finally {
      for (const g of [...gates, detail, list, sessionList, history]) g.release()
      await ctx.close()
    }
  }
} finally { await browser?.close(); await stop() }
