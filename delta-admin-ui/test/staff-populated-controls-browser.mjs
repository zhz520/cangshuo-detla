// node test/staff-populated-controls-browser.mjs LOCAL_DIST NEW_REPORT.json
// Local assets, synthetic reads, no upstream. A passing container width alone is not evidence of an operable control.
import assert from 'node:assert/strict'
import path from 'node:path'
import { createHash } from 'node:crypto'
import { readFile, mkdir, writeFile } from 'node:fs/promises'
import { pathToFileURL } from 'node:url'
import { expectShellTheme, ok, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'

const [input, output] = process.argv.slice(2)
assert.ok(input && !input.includes('://') && path.isAbsolute(output || ''), 'pass local dist and absolute NEW report path')
const dist = path.resolve(input), reportPath = path.resolve(output)
assert.ok(!reportPath.startsWith(dist + path.sep) && path.extname(reportPath) === '.json')
if (process.platform === 'win32') assert.match(reportPath, /^D:\\/i)
const sha = data => createHash('sha256').update(data).digest('hex')
const accounts = ['a', 'b'].map(id => ({ id, name: '测试号 ' + id, appId: 'fixture-' + id,
  mode: id === 'a' ? 'OPEN_PLATFORM' : 'DIRECT', enabled: true, secretConfigured: true }))
const notices = [1, 2].map(id => ({ id, event_type: 'fixture-notice-' + id, user_type: 'ADMIN', user_id: id,
  status: 'SENT', message: '合成通知记录 ' + id, attempts: 1, created_at: '2026-01-01 09:00:00' }))
const entries = [
  ['/admin/order/list', 'orderNo', 'QA-ORDER-', { status: 'IN_PROGRESS', productName: '合成多人服务订单', amount: 30 }],
  ['/product/list', 'name', '合成商品规格组合-', { categoryId: 900001, price: 30, salesCount: 2, status: 1 }],
  ['/admin/user/list', 'nickname', '合成会员资料-', { status: 1, balance: 30, passwordSet: true }]
]
const lists = new Map(entries.map(([endpoint, key, prefix, extra]) => [endpoint,
  [1, 2, 3].map(n => ({ id: 910000 + n, [key]: prefix + n, ...extra }))]))
function reads({ method, pathname: p }) {
  assert.equal(method, 'GET', 'unexpected non-read API request')
  if (lists.has(p)) return ok({ records: lists.get(p), total: 3, current: 1, size: 10, pages: 1 })
  if (p === '/admin/wechat/accounts') return ok(accounts)
  if (p === '/admin/wechat/notification-sender') return ok({ mode: 'AUTO', accountId: 'a', candidates: accounts })
  if (p === '/admin/wechat/notifications') return ok(notices)
  if (p === '/admin/wechat/accounts/a/templates') return ok([{ templateId: 'a-only', title: '合成模板', content: '摘要：{{thing1.DATA}}' }])
  if (p === '/admin/wechat/accounts/a/readiness') return ok({ templateSetup: { status: 'DONE' }, templates: [
    { role: 'ADMIN', scenario: 'new_order', templateId: 'a-only', configured: true, enabled: true, status: 'READY', fields: { thing1: 'message' } },
    { role: 'CS', scenario: 'order_completed', configured: false, status: 'TEMPLATE_MISSING' }] })
}
const button = (scope, name) => scope.getByRole('button', { name, exact: true })
const wx = '/h5/wechat/accounts', alias = '/h5/system/wechat-notices'
const plans = [
  ...[wx, alias].map(route => ({ route, async prepare(main) {
    const records = route === alias, panel = main.getByRole('tabpanel', { name: records ? '通知发送记录' : '模板与场景配置', exact: true })
    await main.getByRole('row').filter({ hasText: '测试号 b' }).waitFor()
    await panel.getByText(records ? 'fixture-notice-2' : 'a-only', { exact: true }).waitFor()
    const header = main.locator('.page-header')
    return [...['刷新', '手动直连', '微信扫码授权'].map(name => [name, button(header, name)]),
      ...(records ? [['刷新记录', button(panel, '刷新记录')]] : [])]
  } })),
  ...['/h5/order/list', '/h5/product/list', '/h5/user/list'].map((route, i) => ({ route, async prepare(main) {
    const name = ['详情', '编辑', '详情'][i], targets = []
    for (const n of [1, 2, 3]) {
      const row = main.getByRole('row').filter({ hasText: entries[i][2] + n })
      await row.waitFor()
      targets.push([name + '#' + n, button(row, name)])
    }
    return targets
  } }))
]
// Vertical scrolling is legitimate, including reaching the last row under a sticky nav.
// Scrolling a local table is allowed, but moving the page sideways to manufacture a hit is not.
async function checkTarget(locator, record, width) {
  await locator.waitFor()
  await locator.evaluate(el => el.scrollIntoView({ behavior: 'instant', block: 'center', inline: 'nearest' }))
  const probe = () => locator.evaluate(el => {
    const r = el.getBoundingClientRect(), x = (r.left + r.right) / 2, y = (r.top + r.bottom) / 2
    const main = el.closest('main'), root = document.documentElement
    return { left: r.left, right: r.right, top: r.top, bottom: r.bottom, rootWidth: root.clientWidth,
      mainWidth: main.clientWidth, mainScrollWidth: main.scrollWidth, pageX: window.scrollX, mainX: main.scrollLeft,
      centerHit: el.contains(document.elementFromPoint(x, y)) }
  })
  record.geometry = await probe()
  // A trial performs the same actionability checks as a click without dispatching a write or auth event.
  await locator.click({ trial: true, timeout: 2500 })
  const g = record.geometry = await probe()
  assert.equal(g.rootWidth, width)
  assert.ok(g.left >= -1 && g.right <= width + 1 && g.right > g.left && g.bottom > g.top && g.centerHit, 'target outside viewport or center occluded')
  assert.ok(Math.abs(g.pageX) < 1 && Math.abs(g.mainX) < 1, 'requires page-wide sideways scrolling')
}
const mod = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(mod) ? pathToFileURL(mod).href : mod)
await mkdir(path.dirname(reportPath), { recursive: true })
const identityFile = path.join(dist, 'cangshuo-version.json')
let identity
try { identity = JSON.parse(await readFile(identityFile, 'utf8')) } catch (e) { if (e.code !== 'ENOENT') throw e }
const report = { dist, identity: identity || null, indexSHA256: sha(await readFile(path.join(dist, 'index.html'))),
  runnerSHA256: sha(await readFile(new URL(import.meta.url))), cases: [] }
const stop = await serveDist(dist)
try {
  const browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  try {
    report.chromium = browser.version()
    for (const width of [360, 390]) for (const [skin, theme] of [['light', 'default'], ['dark', 'dark'], ['frost', 'neumorphism']]) {
      for (const plan of plans) {
        const row = { route: plan.route, width, theme: skin, controls: [] }
        report.cases.push(row)
        const { page, ctx, issues } = await session(browser, { h5: true, theme, override: reads })
        try {
          await page.setViewportSize({ width, height: 844 })
          await page.goto(origin + plan.route, { waitUntil: 'networkidle' })
          await expectShellTheme(page, true, theme)
          const url = new URL(page.url())
          assert.equal(url.pathname, plan.route === alias ? wx : plan.route)
          if (plan.route === alias) assert.equal(url.searchParams.get('tab'), 'records')
          const main = page.getByRole('main')
          const targets = await plan.prepare(main)
          row.layout = await main.evaluate(el => ({ width: el.clientWidth, scroll: el.scrollWidth,
            root: document.documentElement.clientWidth, rootScroll: document.documentElement.scrollWidth }))
          for (const [name, locator] of targets) {
            const target = { name }
            row.controls.push(target)
            try { await checkTarget(locator, target, width); target.pass = true }
            catch (e) { target.pass = false; target.error = e.message.split('\n')[0] }
          }
          assert.deepEqual([...issues], [])
          assert.ok(row.layout.root === width && row.layout.rootScroll <= width + 1 && row.layout.scroll <= row.layout.width + 1, 'page-wide overflow')
          assert.ok(targets.length && row.controls.every(c => c.pass), 'control unreachable')
          row.pass = true
        } catch (e) { row.pass = false; row.error = e.message.split('\n')[0]; row.issues = [...issues] }
        finally { await ctx.close() }
        if (!row.pass) console.error('FAIL', JSON.stringify(row))
      }
    }
  } finally { await browser.close() }
} finally {
  await stop()
  report.passed = report.cases.filter(c => c.pass).length
  report.failed = report.cases.length - report.passed
  await writeFile(reportPath, JSON.stringify(report, null, 2) + '\n', { flag: 'wx' })
}
console.log(JSON.stringify({ cases: report.cases.length, passed: report.passed, failed: report.failed, reportPath }))
assert.equal(report.cases.length, plans.length * 6)
if (report.failed) process.exitCode = 1
