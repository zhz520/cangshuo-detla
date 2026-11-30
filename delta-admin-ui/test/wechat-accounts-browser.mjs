// node test/wechat-accounts-browser.mjs <built-admin-dist>
// Real routed UI and controls, synthetic accounts only. The shared fixture serves
// assets on an ephemeral loopback port and blocks every external request.
import assert from 'node:assert/strict'
import path from 'node:path'
import { mkdir } from 'node:fs/promises'
import { pathToFileURL } from 'node:url'
import { assertResolvedComponents, ok, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'

const pw = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(pw) ? pathToFileURL(pw).href : pw)
const accountsPath = '/admin/wechat/accounts'
const copyPath = '/admin/wechat/custom-copy'
const senderPath = '/admin/wechat/notification-sender'
const recipientsPath = '/admin/wechat/recipients'
const api = (id, suffix) => accountsPath + '/' + id + '/' + suffix
const scene = { role: 'ADMIN', scenario: 'new_order' }
const otherCopy = { 'CS:order_completed': '保留其他场景' }
const mapping = id => ({
  ...scene, templateId: id + '-only', fields: { thing1: 'message' }, url: '/order/' + id,
  miniprogram: { appid: 'fixture-mini', pagepath: 'pages/order' }, enabled: true
})

function accountFixture() {
  const accounts = ['a', 'b'].map(id => ({ id, name: '测试号 ' + id, appId: 'fixture-' + id,
    mode: id === 'a' ? 'OPEN_PLATFORM' : 'DIRECT', secretConfigured: true, enabled: true }))
  const mappings = { a: mapping('a'), b: mapping('b') }
  const writes = []
  let sender = { mode: 'AUTO', accountId: 'a', candidates: accounts }
  let copies = { ...otherCopy }, reads = 0, failCopy = true
  async function override({ pathname: p, method, req }) {
    if (!p.startsWith('/admin/wechat/')) return
    if (method === 'GET') {
      if (p === accountsPath) return ok(accounts)
      if (p === senderPath) return ok(sender)
      if (p === copyPath) return ok({ siteName: '夹具站点', customCopy: copies })
      if (p === recipientsPath) {
        reads++
        return ok({ total: 1, byRole: { CS: 1 }, items: [{ userType: 'CS', userId: 77, displayName: '测试接收人 ' + reads }],
          customerOrigin: reads === 1 ? 'https://customer.invalid' : '', staffOrigin: reads === 1 ? 'https://staff.invalid' : '' })
      }
      if (p === '/admin/wechat/notifications') return ok([])
      if (p === api('open-platform', 'status')) return ok({ ready: false, reason: '测试环境未配置微信' })
      for (const id of ['a', 'b']) {
        if (p === api(id, 'templates')) return ok([{ templateId: id + '-only', title: '原模板', content: '摘要：{{thing1.DATA}}' },
          { templateId: id + '-new', title: '金额模板', content: '订单金额：{{amount9.DATA}}' }])
        if (p === api(id, 'readiness')) return ok({ templateSetup: { status: 'DONE' },
          templates: [
            ...(mappings[id] ? [{ ...mappings[id], configured: true, status: mappings[id].enabled ? 'READY' : 'DISABLED' }] : []),
            { role: 'CS', scenario: 'order_completed', status: 'TEMPLATE_MISSING', configured: false }
          ],
          authoritySchemes: [{ ...scene, fieldSuggestions: [{ type: 'amount', label: '订单金额', source: 'orderAmount' }] }] })
      }
    }
    const body = req.postDataJSON()
    writes.push({ method, p, body })
    if (method === 'PUT' && p === senderPath) { sender = { ...sender, ...body }; return ok(sender) }
    if (method === 'PUT' && p === copyPath) {
      if (failCopy) { failCopy = false; return { status: 200, body: { code: 400, msg: '夹具暂拒保存' } } }
      copies = body.customCopy
      return ok({ customCopy: copies })
    }
    for (const id of ['a', 'b']) {
      if (method === 'PUT' && p === api(id, 'templates')) { mappings[id] = body; return ok(null) }
      if (method === 'DELETE' && p === api(id, 'templates/ADMIN/new_order')) { mappings[id] = null; return ok(null) }
    }
    throw new Error('unexpected fixture request: ' + method + ' ' + p)
  }
  return { override, writes }
}

const btn = (scope, name) => scope.getByRole('button', { name, exact: true })
const tab = (page, name) => page.getByRole('tab', { name, exact: true })
const panel = (page, name) => page.getByRole('tabpanel', { name, exact: true })
const dlg = (page, name) => page.getByRole('dialog', { name, exact: true })
async function click(control) {
  await control.waitFor()
  await control.evaluate(el => {
    if (!el.closest('.el-overlay, .el-popper')) el.scrollIntoView({ block: 'center', inline: 'center', behavior: 'instant' })
  })
  await control.click()
}
async function picture(scope, name) {
  if (!process.env.ACCOUNTS_PROOF_DIR) return
  await mkdir(process.env.ACCOUNTS_PROOF_DIR, { recursive: true })
  await scope.screenshot({ path: path.join(process.env.ACCOUNTS_PROOF_DIR, name + '.png'), animations: 'disabled' })
}

async function exercise(browser, h5) {
  const prefix = h5 ? '/h5' : '', pathname = prefix + '/wechat/accounts', layout = h5 ? 'h5' : 'pc'
  const fixture = accountFixture()
  const { ctx, page, issues } = await session(browser, { h5, theme: h5 ? 'dark' : 'default', override: fixture.override })
  // Do not overwrite the operator's OS clipboard.
  await ctx.addInitScript(() => Object.defineProperty(navigator, 'clipboard', { value: {
    writeText: async value => { window.fixtureClipboard = value }
  } }))
  const expected = []
  async function write(method, p, body, action) {
    const [res] = await Promise.all([page.waitForResponse(r => r.url() === origin + '/api' + p && r.request().method() === method), action()])
    assert.equal(res.status(), 200)
    expected.push({ method, p, body })
    assert.deepEqual(fixture.writes, expected)
  }
  try {
    await page.goto(origin + pathname)
    const table = panel(page, '模板与场景配置')
    const row = table.getByRole('row').filter({ hasText: 'new_order' })
    await row.getByText('a-only', { exact: true }).waitFor()
    const unconfigured = table.getByRole('row').filter({ hasText: 'order_completed' })
    assert.ok(await unconfigured.getByRole('switch').isDisabled())
    assert.equal(await btn(unconfigured, '删除').count(), 0)
    await assertResolvedComponents(page)
    await click(btn(page, '微信扫码授权'))
    const auth = dlg(page, '微信扫码授权')
    await auth.getByText('测试环境未配置微信').waitFor()
    assert.equal(await auth.getByRole('link').count(), 0)
    await click(btn(auth, '关闭'))
    await auth.waitFor({ state: 'hidden' })

    // This is a real Element switch change. The complete original mapping, not
    // the sender account or a view-model projection, is the expected PUT body.
    await write('PUT', api('a', 'templates'), { ...mapping('a'), enabled: false }, () => click(row.locator('.el-switch')))
    await row.getByText('已停用', { exact: true }).waitFor()
    await click(btn(row, '编辑映射'))
    const dialog = dlg(page, '编辑模板映射')
    await dialog.getByText('原模板 · a-only', { exact: true }).waitFor()
    await assertResolvedComponents(page)
    await picture(dialog, layout + '-mapping')
    const select = dialog.getByRole('combobox', { name: '微信模板 ID' })
    await click(select)
    assert.equal(await page.getByRole('option', { name: /b-only|b-new/ }).count(), 0)
    await page.getByRole('option', { name: '金额模板 · a-new', exact: true }).click()
    assert.equal(await dialog.getByPlaceholder('例如 thing1').inputValue(), 'amount9')
    await click(btn(dialog, '添加参数'))
    await click(btn(dialog, '保存映射'))
    await page.getByText('请为每个模板字段选择数据来源', { exact: true }).waitFor()
    assert.deepEqual(fixture.writes, expected)
    await click(btn(dialog.locator('.field-row').last(), '删除'))
    await dialog.getByRole('textbox', { name: '消息点击链接（选填）' }).fill('  /order/updated  ')
    await write('PUT', api('a', 'templates'), { ...mapping('a'), enabled: false, templateId: 'a-new',
      fields: { amount9: 'orderAmount' }, url: '/order/updated' }, () => click(btn(dialog, '保存映射')))
    await row.getByText('a-new', { exact: true }).waitFor()

    await click(btn(row, '编辑文案'))
    const copy = dlg(page, '编辑个性化通知文案')
    const input = copy.locator('textarea')
    await input.fill('  欢迎')
    await click(btn(copy, '站点名称 {siteName}'))
    await copy.getByText('欢迎夹具站点', { exact: true }).waitFor()
    const copies = { customCopy: { ...otherCopy, 'ADMIN:new_order': '欢迎{siteName}' } }
    await write('PUT', copyPath, copies, () => click(btn(copy, '保存文案')))
    await page.getByText('夹具暂拒保存', { exact: true }).first().waitFor()
    assert.equal(await input.inputValue(), '  欢迎{siteName}')
    await write('PUT', copyPath, copies, () => click(btn(copy, '保存文案')))
    await row.getByText('欢迎{siteName}', { exact: true }).waitFor()
    await click(btn(row, '编辑文案'))
    await input.fill('丢弃此草稿')
    await click(btn(copy, '取消'))
    await click(btn(row, '编辑文案'))
    assert.equal(await input.inputValue(), '欢迎{siteName}')
    await write('PUT', copyPath, { customCopy: otherCopy }, () => click(btn(copy, '恢复默认')))
    await row.getByText('使用系统默认文案', { exact: true }).waitFor()

    const sender = page.locator('.sender-controls .el-select__wrapper')
    await click(sender)
    await page.getByRole('option', { name: '测试号 b · fixture-b', exact: true }).click()
    const confirm = dlg(page, '确认发件设置')
    await click(btn(confirm, '取消'))
    assert.deepEqual(fixture.writes, expected)
    await click(sender)
    await page.getByRole('option', { name: '测试号 b · fixture-b', exact: true }).click()
    await write('PUT', senderPath, { mode: 'MANUAL', accountId: 'b' }, () => click(btn(confirm, '确定')))
    await page.locator('.sender-toolbar').getByText(/测试号 b（关闭后/).waitFor()
    await row.getByText('a-new', { exact: true }).waitFor() // sender B is not the managed account A

    await click(btn(page.getByRole('row').filter({ hasText: 'fixture-b' }), '管理'))
    await row.getByText('b-only', { exact: true }).waitFor()
    await click(btn(row, '编辑映射'))
    assert.equal(await dialog.getByPlaceholder('例如 thing1').inputValue(), 'thing1')
    await select.fill('manual-b')
    await page.getByRole('option', { name: 'manual-b', exact: true }).click()
    const key = dialog.getByPlaceholder('例如 thing1')
    assert.equal(await key.inputValue(), '', 'changing the template must discard the old keys')
    await key.fill('thing8')
    await click(dialog.locator('.field-row .el-select__wrapper'))
    await page.getByRole('option', { name: '业务正文摘要（message）', exact: true }).click()
    await write('PUT', api('b', 'templates'), { ...mapping('b'), templateId: 'manual-b', fields: { thing8: 'message' } },
      () => click(btn(dialog, '保存映射')))
    await row.getByText('manual-b', { exact: true }).waitFor()
    await click(btn(row, '删除'))
    await click(btn(dlg(page, '删除模板映射'), '取消'))
    assert.deepEqual(fixture.writes, expected)
    await click(btn(row, '删除'))
    await write('DELETE', api('b', 'templates/ADMIN/new_order'), {}, () => click(btn(dlg(page, '删除模板映射'), '确定')))
    await row.waitFor({ state: 'hidden' })

    await click(tab(page, '接收人与绑定'))
    const bindings = panel(page, '接收人与绑定')
    await bindings.getByText('测试接收人 1', { exact: true }).waitFor()
    assert.equal(new URL(page.url()).searchParams.get('tab'), 'recipients')
    await picture(bindings, layout + '-recipients')
    await click(btn(bindings, '复制客户/打手绑定链接'))
    assert.equal(await page.evaluate(() => window.fixtureClipboard), 'https://customer.invalid/account/wechat-notifications')
    await click(btn(bindings, '复制管理员/客服绑定链接'))
    assert.equal(await page.evaluate(() => window.fixtureClipboard), 'https://staff.invalid/h5/wechat-binding')
    await click(btn(bindings, '刷新绑定'))
    await bindings.getByText('测试接收人 2', { exact: true }).waitFor()
    await click(btn(bindings, '复制客户/打手绑定链接'))
    await page.getByText(/请先在系统配置.*客户 H5 地址/).waitFor()
    await click(btn(bindings, '复制管理员/客服绑定链接'))
    assert.equal(await page.evaluate(() => window.fixtureClipboard), origin + '/h5/wechat-binding')
    await page.reload()
    await bindings.getByText('测试接收人 3', { exact: true }).waitFor()
    await click(tab(page, '通知发送记录'))
    await panel(page, '通知发送记录').getByText('公众号通知发送记录', { exact: true }).waitFor()
    await click(btn(page, '功能商城总开关'))
    await page.waitForURL(origin + prefix + '/platform/features')
    assert.deepEqual(fixture.writes, expected)
    assert.deepEqual([...issues], [])
    console.log('PASS interactions', pathname, JSON.stringify(expected))
  } catch (e) { if (issues.size) console.error([...issues]); throw e }
  finally { await ctx.close() }
}

async function accountActions(browser) {
  let account = { id: 'direct', name: '本地直连', appId: 'fixture-direct', mode: 'DIRECT', secretConfigured: true, enabled: true }
  const seen = []
  const { page, ctx, issues } = await session(browser, { override: ({ pathname: p, method, req }) => {
    if (p === accountsPath && method === 'GET') return ok(account ? [account] : [])
    if (p === api('direct', 'readiness')) return ok({ templates: [], templateSetup: { status: 'NOT_STARTED' } })
    if (p === api('direct', 'templates') && method === 'GET') return ok([])
    if (p === api('open-platform', 'status') && method === 'GET') return ok({ ready: true })
    if (method === 'GET') return
    seen.push(method + ' ' + p)
    if (method === 'POST' && p === api('open-platform', 'start')) return ok({ authorizationUrl: origin + '/fixture-authorization',
      state: 'fixture-state', expiresAt: new Date(Date.now() + 120000).toISOString() })
    if (method === 'POST' && p === api('open-platform', 'complete')) {
      assert.deepEqual(req.postDataJSON(), { state: 'fixture-state' })
      return ok({ status: 'AUTHORIZED', account })
    }
    if (method === 'POST' && [api('direct', 'templates/provision'), api('direct', 'templates/sync')].includes(p)) return ok([])
    if (method === 'POST' && p === accountsPath) {
      const data = req.postDataJSON()
      assert.equal(data.id, account.id)
      assert.equal(data.name, '本地改名')
      assert.equal(data.appSecret, '', 'editing without a new credential must keep the old one')
      account = { ...account, name: data.name }
      return ok(account)
    }
    if (method === 'DELETE' && p === accountsPath + '/direct') { account = null; return ok(null) }
    throw new Error('unexpected write: ' + method + ' ' + p)
  } })
  try {
    await ctx.route(origin + '/fixture-authorization', r => r.fulfill({ contentType: 'text/html; charset=utf-8', body: '<h1>本地授权窗口夹具</h1>' }))
    await page.goto(origin + '/wechat/accounts')
    await btn(page, '微信扫码授权').click()
    const auth = dlg(page, '微信扫码授权')
    const [popup] = await Promise.all([ctx.waitForEvent('page'), auth.getByRole('link', { name: /打开扫码窗口/ }).click()])
    await popup.getByRole('heading', { name: '本地授权窗口夹具' }).waitFor()
    await auth.waitFor({ state: 'hidden' })
    await popup.close()
    for (const [name, endpoint] of [['一键自动配置模板', 'templates/provision'], ['同步模板库', 'templates/sync']]) {
      await Promise.all([page.waitForResponse(origin + '/api' + api('direct', endpoint)), btn(page, name).click()])
    }
    const direct = page.getByRole('row').filter({ hasText: 'fixture-direct' })
    await btn(direct, '编辑').click()
    const edit = dlg(page, '编辑公众号')
    await edit.getByRole('textbox', { name: '公众号名称' }).fill('本地改名')
    await btn(edit, '保存').click()
    await direct.getByText('本地改名', { exact: true }).waitFor()
    await btn(direct, '删除').click()
    await btn(dlg(page, '删除公众号'), '取消').click()
    await btn(direct, '删除').click()
    await btn(dlg(page, '删除公众号'), '确定').click()
    await page.getByText('先新增或扫码授权一个公众号', { exact: true }).waitFor()
    assert.deepEqual(seen, [api('open-platform', 'start'), api('open-platform', 'complete'),
      api('direct', 'templates/provision'), api('direct', 'templates/sync'), accountsPath].map(p => 'POST ' + p)
      .concat('DELETE ' + accountsPath + '/direct'))
    assert.deepEqual([...issues], [])
    console.log('PASS local authorization popup + polling (fixture, not WeChat), direct-account provision/sync/edit/delete/empty', seen.join('; '))
  } finally { await ctx.close() }
}


async function guard(browser, h5, auth, scenario) {
  const prefix = h5 ? '/h5' : '', attempts = []
  const { page, ctx, issues } = await session(browser, { h5, auth, scenario, override: ({ method, pathname }) => {
    if (pathname.startsWith('/admin/wechat/')) attempts.push(method + ' ' + pathname)
  } })
  try {
    await page.goto(origin + prefix + '/wechat/accounts?tab=recipients')
    const expected = prefix + (auth === 'anonymous' ? '/login' : '/403')
    await page.waitForURL(url => url.pathname === expected)
    if (auth === 'anonymous') assert.equal(new URL(page.url()).searchParams.get('redirect'), prefix + '/wechat/accounts?tab=recipients')
    else await page.getByRole('heading', { name: '403' }).waitFor()
    assert.equal(await page.locator('.wechat-accounts').count(), 0)
    assert.deepEqual(attempts, [])
    assert.deepEqual([...issues], [])
    console.log('PASS guard', prefix || 'PC', auth, scenario, '→', expected, '(0 WeChat API calls)')
  } finally { await ctx.close() }
}

assert.ok(process.argv[2], 'pass a local dist directory')
const stop = await serveDist(path.resolve(process.argv[2]))
try {
  const browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  try {
    await accountActions(browser)
    for (const h5 of [false, true]) {
      await exercise(browser, h5)
      for (const [auth, scenario] of [['anonymous', 'normal'], ['cs', 'normal'], ['admin', 'permission-denied'], ['admin', 'feature-denied']])
        await guard(browser, h5, auth, scenario)
    }
  } finally { await browser.close() }
} finally { await stop() }
