// Build delta-admin-ui, then: node test/h5-v4-browser.mjs [local-dist]
// Same Playwright module/executable overrides as staff-queue-badges-browser.mjs.
// No development proxy, backend, customer records or persisted browser profile.
import assert from 'node:assert/strict'
import path from 'node:path'
import { mkdir } from 'node:fs/promises'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { assertResolvedComponents, ok, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'
import { dashboardRead, entryOptions } from './dashboard-entry-fixture.mjs'

const mod = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(mod) ? pathToFileURL(mod).href : mod)
const dist = path.resolve(process.argv[2] || fileURLToPath(new URL('../dist', import.meta.url)))
// Optional directory for local synthetic screenshots; off in normal CI runs.
const evidence = process.env.H5_QA_EVIDENCE
if (evidence) { assert.ok(path.isAbsolute(evidence)); await mkdir(evidence, { recursive: true }) }
const ids = ['light', 'dark', 'frost']
const paths = { 工作台: '/h5/dashboard', 订单: '/h5/order/list', 待办: '/h5/tasks', 消息: '/h5/messages', 我的: '/h5/profile', 全部功能: '/h5/modules' }
const ordinary = Object.keys(paths).slice(0, 5)
const nav = page => page.locator('.h5-bottom-nav')
const tab = (page, label) => nav(page).getByRole('button', { name: new RegExp('^' + label) })
// During SharedAxis the inert exit remains painted, but only the destination is actionable.
const main = page => page.getByRole('main').locator('.h5-page-frame:not([inert])')
async function openTab(page, label) {
  await tab(page, label).click()
  await page.waitForURL(origin + paths[label])
  await nav(page).locator('button[aria-current="page"]').filter({ hasText: label }).waitFor()
  assert.equal(await nav(page).locator('[aria-current="page"]').count(), 1)
}
async function layout(page, names) {
  const buttons = nav(page).locator('button')
  assert.equal(await buttons.count(), names.length)
  for (const [i, name] of names.entries()) {
    assert.ok((await buttons.nth(i).getAttribute('aria-label')).startsWith(name), name)
    const rect = await buttons.nth(i).boundingBox()
    assert.ok(rect && rect.width >= 44 && rect.height >= 44 && rect.x >= -1 &&
      rect.x + rect.width <= page.viewportSize().width + 1 && rect.y + rect.height <= page.viewportSize().height + 1, name + ' touch target')
  }
  assert.ok(await page.evaluate(() => {
    const area = document.querySelector('main')
    return document.documentElement.scrollWidth <= innerWidth && area.scrollWidth <= area.clientWidth + 1
  }), 'horizontal overflow on ' + new URL(page.url()).pathname)
}
async function choose(page, id) {
  await page.getByRole('button', { name: /主题外观/ }).click()
  const options = page.locator('button[data-theme-option]')
  await options.first().waitFor()
  assert.deepEqual(await options.evaluateAll(nodes => nodes.map(n => n.dataset.themeOption).sort()), [...ids].sort())
  await page.locator('button[data-theme-option="' + id + '"]').click()
  await options.first().waitFor({ state: 'hidden' })
  await themeIs(page, id)
}
const themeIs = (page, id) => page.waitForFunction(id => document.documentElement.dataset.h5Theme === id, id)
const paint = page => page.locator('.h5-shell').evaluate(el => {
  const s = getComputedStyle(el)
  return [s.backgroundColor, s.backgroundImage, s.color].join('|')
})
function data(input) {
  if (input.method !== 'GET') return
  if (input.pathname === '/workbench/tasks') return ok({ tasks: [{ id: 4801, kind: 'REFUND', version: 1, title: '夹具退款待办', reference: 'QA-V4-4801', unread: false }], hasMore: false })
  if (input.pathname === '/message/list') return ok({ records: [{ id: 4802, title: '夹具系统通知', content: '本地系统消息', isRead: true }], total: 1 })
  if (input.pathname === '/admin/order/list') return ok({ records: [{ id: 4803, orderNo: 'QA-V4-4803', productName: '夹具服务', status: 'PAID', amount: 30 }], total: 1 })
  return dashboardRead(input)
}
const stop = await serveDist(dist)
let browser, passed = 0
const failures = []
async function run(label, options, action) {
  const { page, ctx, issues } = await session(browser, options)
  try {
    await action(page)
    await assertResolvedComponents(page)
    assert.deepEqual([...issues], [])
    console.log('PASS', label); passed++
  } catch (e) {
    failures.push(label)
    console.error('FAIL', label, new URL(page.url()).pathname, [...issues], e.message)
  } finally { await ctx.close() }
}
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  for (const width of [320, 360, 390]) {
    await run(width + 'px × light/dark/frost × five tabs + refresh/back/PC', { h5: true, reduced: width === 320, override: data }, async page => {
      await page.setViewportSize({ width, height: 844 })
      await page.goto(origin + '/h5')
      await themeIs(page, 'light')
      const colors = new Set()
      for (const id of ids) {
        await openTab(page, '我的')
        await choose(page, id)
        await page.reload()
        await themeIs(page, id)
        await page.getByRole('button', { name: /主题外观/ }).waitFor()
        colors.add(await paint(page))
        for (const label of ordinary) {
          await openTab(page, label)
          if (label === '工作台') await main(page).getByText('47', { exact: true }).first().waitFor()
          if (label === '订单') await main(page).getByText('QA-V4-4803', { exact: true }).first().waitFor()
          if (label === '待办') await main(page).getByText('夹具退款待办', { exact: true }).waitFor()
          if (label === '消息') await main(page).getByText('系统通知', { exact: true }).first().waitFor()
          if (label === '我的') await main(page).getByRole('button', { name: /编辑资料/ }).waitFor()
          await layout(page, ordinary)
          await themeIs(page, id)
          if (label === '工作台' && evidence) await page.screenshot({ path: path.join(evidence, 'dashboard-' + width + '-' + id + '.png'), animations: 'disabled' })
        }
        await main(page).getByText('系统通知', { exact: true }).click()
        await page.waitForURL(origin + '/h5/notices')
        await main(page).getByText('夹具系统通知').waitFor()
        await page.getByRole('button', { name: '返回上一页' }).click()
        await page.waitForURL(origin + paths.我的)
        await openTab(page, '工作台')
        await page.getByRole('link', { name: '全部功能', exact: true }).first().click()
        await page.waitForURL(origin + paths.全部功能)
        await main(page).getByText('打手管理', { exact: true }).click()
        await page.waitForURL(origin + '/h5/player')
        await page.goBack()
        await page.waitForURL(origin + paths.全部功能)
        await main(page).getByText('打手管理', { exact: true }).waitFor()
        await themeIs(page, id)
      }
      assert.equal(colors.size, 3, 'theme choices must change the painted shell')
      await openTab(page, '我的')
      await main(page).getByText('电脑版', { exact: true }).click()
      await page.waitForURL(origin + '/dashboard')
      await page.locator('.dashboard-desktop').waitFor()
      assert.equal(await nav(page).count(), 0)
      assert.equal(await page.locator('html').getAttribute('data-h5-theme'), null)
      assert.equal(await page.locator('html').getAttribute('data-theme') || 'default', 'default')
      await page.goto(origin + '/h5/profile')
      await themeIs(page, 'frost')
    })
  }
  const privateReads = []
  await run('restricted CS: invisible order + direct 403 without private API read', { h5: true, auth: 'cs', override: input => {
    if (input.pathname === '/cs/permissions') return ok(['withdraw.review'])
    if (['/admin/order/list', '/cs/order/list', '/system/admin/list'].includes(input.pathname)) privateReads.push(input.pathname)
    return data(input)
  } }, async page => {
    await page.goto(origin + paths.工作台)
    await tab(page, '我的').waitFor()
    await layout(page, ['工作台', '待办', '消息', '我的'])
    await page.goto(origin + paths.全部功能)
    await main(page).getByText('押金退款', { exact: true }).waitFor()
    assert.equal(await main(page).getByText('订单列表', { exact: true }).count(), 0)
    for (const denied of [paths.订单, '/h5/system/admin']) {
      await page.goto(origin + denied); await page.waitForURL(origin + '/h5/403')
      await page.getByRole('heading', { name: '403' }).waitFor()
    }
    assert.deepEqual(privateReads, [])
  })
  const csReads = []
  await run('CS with order.read: orders accessible; admin-only identity queue still denied', { h5: true, auth: 'cs', override: input => {
    if (input.pathname === '/cs/permissions') return ok(['order.read', 'user.manage'])
    if (input.pathname === '/cs/order/list') {
      csReads.push(input.pathname)
      return ok({ records: [{ id: 4804, orderNo: 'QA-CS-4804', status: 'PAID', productName: '夹具服务', amount: 20 }], total: 1 })
    }
    if (input.pathname === '/admin/order/list' || input.pathname.startsWith('/admin/identity/applications')) throw Error('restricted read')
    return data(input)
  } }, async page => {
    await page.goto(origin + '/h5/dashboard')
    await openTab(page, '订单')
    await main(page).getByText('QA-CS-4804', { exact: true }).first().waitFor()
    assert.ok(csReads.length)
    await openTab(page, '消息')
    await main(page).getByRole('link', { name: /系统通知/ }).waitFor()
    assert.equal(await main(page).getByRole('link', { name: /客服会话/ }).count(), 0)
    await page.goto(origin + '/h5/user/identity-review')
    await page.waitForURL(origin + '/h5/403')
    await page.getByRole('heading', { name: '403' }).waitFor()
  })
  // Grant/role filtering is not enough: enabled entitlements gate direct deep links too.
  const identityReads = []
  await run('feature denied: no identity queue, no private application reads', { h5: true, scenario: 'feature-denied', override: input => {
    if (input.pathname.startsWith('/admin/identity/applications')) identityReads.push(input.pathname)
  } }, async page => {
    await page.goto(origin + '/h5/modules')
    await main(page).getByText('打手管理', { exact: true }).waitFor()
    assert.equal(await main(page).getByText('实名审核', { exact: true }).count(), 0)
    await page.goto(origin + '/h5/user/identity-review')
    await page.waitForURL(origin + '/h5/403')
    await page.getByRole('heading', { name: '403' }).waitFor()
    assert.deepEqual(identityReads, [])
  })
  await run('message preview → selected chat; search filters existing sessions, not server history', { h5: true, override: input => {
    if (input.pathname === '/cs/chat/sessions') return ok({ records: [
      { id: 81, targetName: '夹具会话甲', status: 'OPEN', type: 'USER_CS', lastMessage: '演练甲' },
      { id: 82, targetName: '夹具会话乙', status: 'OPEN', type: 'USER_CS', lastMessage: '演练乙' }
    ] })
    if (input.pathname === '/common/chat/session/82') return ok({ id: 82, targetName: '夹具会话乙', status:'OPEN', type:'USER_CS' })
    if (input.method === 'POST' && input.pathname === '/common/chat/message/read') return ok(null)
    return data(input)
  } }, async page => {
    await page.goto(origin + paths.消息)
    const preview = main(page).getByRole('button', { name: /夹具会话乙/ })
    await preview.click()
    await page.waitForURL(url => url.pathname === '/h5/chat/service' && url.searchParams.get('sessionId') === '82')
    await page.locator('.chat-title').filter({ hasText: '夹具会话乙' }).waitFor()
    await page.getByRole('textbox', { name: '回复内容' }).waitFor()
    await page.getByRole('button', { name: /返回会话列表/ }).click()
    const search = page.getByRole('searchbox', { name: '搜索当前会话列表' })
    await search.fill('演练甲')
    await main(page).getByRole('button', { name: /夹具会话甲/ }).waitFor()
    assert.equal(await main(page).getByRole('button', { name: /夹具会话乙/ }).count(), 0)
    await search.fill('不存在的会话')
    await main(page).getByText('没有匹配的会话').waitFor()
    await search.fill('')
    await main(page).getByRole('button', { name: /夹具会话乙/ }).waitFor()
  })
  let unread = true, receiptWrites = 0
  await run('CS notice receipt: failed write retains badge, successful read clears it after reload', { h5: true, auth: 'cs', override: input => {
    const { pathname, method } = input
    if (method === 'GET') {
      if (pathname === '/cs/permissions') return ok(['withdraw.review'])
      if (pathname === '/workbench/summary') return ok({ categories: [], systemUnread: Number(unread) })
      if (pathname === '/message/list') return ok({ total: 1, records: [{ id: 92, title: '待阅夹具通知', content: '仅供本地验收', isRead: !unread }] })
    } else if (method === 'POST' && pathname === '/message/read/92') {
      if (++receiptWrites === 1) return { status: 200, body: { code: 409, msg: '本地回执未保存' } }
      unread = false
      return ok(null)
    }
  } }, async page => {
    await page.goto(origin + paths.我的)
    const badge = tab(page, '消息').getByText('1', { exact: true })
    await badge.waitFor()
    await main(page).getByRole('link', { name: /系统通知/ }).click()
    await page.waitForURL(origin + '/h5/notices')
    const mark = main(page).getByRole('button', { name: '标为已读', exact: true })
    await mark.click()
    await page.getByText('本地回执未保存', { exact: true }).first().waitFor()
    assert.equal(await badge.isVisible(), true)
    // A rejected write is not a read receipt; reload must still offer the action.
    await page.reload()
    await mark.click()
    await mark.waitFor({ state: 'detached' })
    await badge.waitFor({ state: 'detached' })
    assert.equal(receiptWrites, 2)
    await page.reload(); await main(page).getByText('待阅夹具通知', { exact: true }).waitFor()
    assert.equal(await mark.count(), 0); assert.equal(await badge.count(), 0)
  })
  await run('demo: three tabs + read-only dashboard + no account mutations', entryOptions(true, 'demo', 'default'), async page => {
    await page.goto(origin + '/h5')
    await main(page).getByText('演示商品样本').waitFor()
    await layout(page, ['工作台', '全部功能', '我的'])
    await openTab(page, '全部功能')
    await openTab(page, '我的')
    await page.getByRole('button', { name: /主题外观/ }).waitFor()
    for (const label of ['编辑资料', '修改密码']) assert.equal(await main(page).getByRole('button', { name: new RegExp(label) }).count(), 0)
  })
  await run('anonymous bookmark remains in H5 login', { auth: 'anonymous', h5: true }, async page => {
    await page.goto(origin + paths.待办)
    await page.getByPlaceholder('用户名').waitFor()
    const url = new URL(page.url())
    assert.equal(url.pathname, '/h5/login'); assert.equal(url.searchParams.get('redirect'), paths.待办)
    assert.equal(await nav(page).count(), 0)
  })
} finally { await browser?.close(); await stop() }
console.log('V4 journeys:', passed, 'passed;', failures.length, 'failed')
assert.deepEqual(failures, [])
