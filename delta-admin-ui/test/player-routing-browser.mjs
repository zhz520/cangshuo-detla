// node test/player-routing-browser.mjs <isolated-dist> [case-name]
// Reuse the closed loopback transport. No credentials, deployed hosts, or real tenant records.
import assert from 'node:assert/strict'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { mkdir } from 'node:fs/promises'
import { expectShellTheme, assertResolvedComponents, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'
import { playerRoutingFixture, routing } from './player-routing-fixture.mjs'

const pw = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium, devices } = await import(path.isAbsolute(pw) ? pathToFileURL(pw).href : pw)
const btn = (s, name) => s.getByRole('button', { name, exact: true })
const dlg = (p, name) => p.getByRole('dialog', { name, exact: true })
const row = (p, text) => p.getByRole('row').filter({ has: p.getByText(text, { exact: true }) })
const combo = (s, name) => s.getByRole('combobox', { name })
const hidden = locator => locator.waitFor({ state: 'hidden' })
const writes = calls => calls.filter(r => r.method !== 'GET')

const touchPages = new WeakSet()
async function click(control) {
  await control.waitFor()
  await control.evaluate(el => {
    if (!el.closest('.el-overlay, .el-popper')) el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' })
  })
  if (touchPages.has(control.page())) await control.tap()
  else await control.click()
}
async function focused(control) {
  const handle=await control.elementHandle()
  try { await control.page().waitForFunction(el => el === document.activeElement, handle) }
  catch(error) {
    const state=await control.evaluate(el=>({ target:el.tagName, row:el.dataset.playerActions, inert:!!el.closest('[inert]'),
      active:document.activeElement?.tagName, activeRow:document.activeElement?.dataset?.playerActions,
      activeClass:document.activeElement?.className, matches:document.activeElement===el }))
    throw Error('Expected keyboard focus on originating control: '+JSON.stringify(state),{cause:error})
  } finally { await handle.dispose() }
}
const openSelect = control => click(control.locator('xpath=ancestor::div[contains(@class, "el-select__wrapper")][1]'))
async function choose(p, select, label) {
  await openSelect(select)
  await click(p.getByRole('option', { name: label, exact: true }))
}
async function bounds(p, surface) {
  const measured = await surface.evaluate(el => {
    const inside = el.querySelector('.el-dialog__body') || el
    const box = (el.querySelector('.el-dialog') || el).getBoundingClientRect()
    return { screen: innerWidth, doc: document.documentElement.scrollWidth, left: Math.round(box.left),
      right: Math.round(box.right), content: inside.clientWidth, scroll: inside.scrollWidth }
  })
  assert.ok(measured.doc <= measured.screen + 1 && measured.left >= -1 && measured.right <= measured.screen + 1 &&
    measured.scroll <= measured.content + 1, JSON.stringify(measured))
  await assertResolvedComponents(p)
  return measured
}
async function shot(p, name) {
  if (!process.env.P2C_PROOF_DIR) return
  await mkdir(process.env.P2C_PROOF_DIR, { recursive: true })
  await p.screenshot({ path: path.join(process.env.P2C_PROOF_DIR, name + '.png'), animations: 'disabled' })
}
const response = (p, endpoint, method = 'GET') => p.waitForResponse(r =>
  new URL(r.url()).pathname === '/api' + endpoint && r.request().method() === method)
async function mutate(p, f, expected, readBack, action) {
  const start = f.calls.length
  await Promise.all([response(p, expected.p, expected.method), ...(readBack ? [response(p, readBack)] : []), action()])
  const calls = f.calls.slice(start)
  assert.deepEqual(writes(calls), [{ query: {}, body: null, ...expected }])
  if (readBack) assert.ok(calls.findIndex(c => c.p === readBack && c.method === 'GET') > calls.findIndex(c => c.method !== 'GET'))
  console.log('  request', JSON.stringify(writes(calls)[0]), readBack ? 'then GET ' + readBack : '(server rejected)')
}
async function menu(p, record, action) {
  await click(btn(row(p, record), '更多'))
  await click(p.getByRole('menuitem', { name: action, exact: true }))
}

async function players({ p, f, prefix, role, name }) {
  const list = '/' + role + '/player/list', admin = role === 'admin'
  await p.goto(origin + prefix + '/player?taskId=37')
  await row(p, '申请甲').waitFor()
  assert.equal(await row(p, '申请甲').getByRole('img', { name: '认证打手' }).count(), 0)
  const bar = p.getByRole('search', { name: '打手筛选' })
  console.log('  toolbar', await bounds(p, bar))
  const keyword = bar.getByRole('textbox', { name: '关键词' })
  await shot(p, name + '-filters')
  await keyword.fill('申请甲')
  await choose(p, combo(bar, '状态'), '待审核')
  const offset = f.calls.length
  await Promise.all([response(p, list), keyword.press('Enter')])
  assert.deepEqual(f.calls.slice(offset).filter(c => c.p === list).map(c => c.query),
    [{ pageNum: '1', pageSize: '10', keyword: '申请甲', status: 'PENDING', taskId: '37' }])
  await Promise.all([response(p, list), click(btn(bar, '重置'))])
  assert.deepEqual(f.calls.filter(c => c.p === list).at(-1).query,
    { pageNum: '1', pageSize: '10', keyword: '', status: '', taskId: '37' })
  await click(btn(p, '查看全部记录'))
  await row(p, '申请乙').waitFor()
  assert.equal(new URL(p.url()).pathname, prefix + '/player')
  assert.equal(await btn(p, '管理等级分类').count(), admin ? 1 : 0)

  // Exercise the neighbouring dialogs on the actual routed page, without invoking a mutation.
  await click(btn(row(p, '申请甲'), '详情'))
  const detail = dlg(p, '打手详情')
  for (const text of ['资料甲', '教学甲', '复盘', '入账备注']) await detail.getByText(text, { exact: true }).waitFor()
  assert.equal(await btn(detail, '保存').count(), admin ? 1 : 0)
  if (admin) await detail.getByText('QA-DEPOSIT', { exact: true }).waitFor()
  await p.keyboard.press('Escape'); await hidden(detail)
  for (const [op, title, text] of [
    ['订单', '申请甲 的订单', 'QA-ORDER'], ...(admin ? [['评价', '申请甲 的评价', '服务评价']] : [])
  ]) {
    await menu(p, '申请甲', op)
    const d = dlg(p, title)
    await d.getByText(text, { exact: true }).waitFor()
    await p.keyboard.press('Escape'); await hidden(d)
  }
  await menu(p, '申请甲', admin ? '编辑' : '改名')
  const edit = dlg(p, admin ? '编辑打手信息' : '修改昵称')
  assert.equal(await edit.getByRole('textbox', { name: '昵称', exact: true }).inputValue(), '申请甲')
  await click(btn(edit, '取消')); await hidden(edit)
  if (admin) {
    await click(row(p, '申请甲').locator('.el-checkbox'))
    await click(btn(p, '批量驳回'))
    const batch = dlg(p, '批量驳回入驻申请')
    await batch.getByRole('textbox').fill('仅为草稿')
    await click(btn(batch, '取消')); await hidden(batch)
    await click(btn(p, '批量驳回'))
    assert.equal(await batch.getByRole('textbox').inputValue(), '')
    await p.keyboard.press('Escape'); await hidden(batch)
    await click(btn(p, '取消选择'))
  }

  const rejection = dlg(p, '驳回入驻申请')
  await menu(p, '申请甲', '驳回')
  const reason = rejection.getByRole('textbox', { name: '驳回原因' })
  await focused(reason)
  assert.ok(await btn(rejection, '确定驳回').isDisabled())
  for (const key of ['Tab', 'Tab', 'Shift+Tab', 'Shift+Tab']) {
    await p.keyboard.press(key)
    assert.ok(await rejection.evaluate(el => el.contains(document.activeElement)), 'focus escaped review dialog')
  }
  await reason.fill('不应提交')
  await click(btn(rejection, '取消')); await hidden(rejection); await focused(btn(row(p, '申请甲'), '更多'))
  await menu(p, '申请乙', '驳回'); await focused(reason); assert.equal(await reason.inputValue(), '')
  await p.keyboard.press('Escape'); await hidden(rejection); await focused(btn(row(p, '申请乙'), '更多'))

  const approval = dlg(p, '通过入驻审核')
  await menu(p, '申请甲', '通过')
  await focused(approval.locator('.review-summary'))
  for (const value of ['申请甲', '资料甲', '排位甲', '教学甲', '138****0037']) await approval.getByText(value, { exact: true }).waitFor()
  const select = combo(approval, '分配等级')
  assert.equal(await select.count(), admin ? 1 : 0)
  if (admin) {
    await openSelect(select)
    assert.equal(await p.getByRole('option', { name: '停用等级' }).count(), 0)
    await click(p.getByRole('option', { name: '专精', exact: true }))
  }
  await click(btn(approval, '取消')); await hidden(approval); await focused(btn(row(p, '申请甲'), '更多'))
  assert.deepEqual(writes(f.calls), [])
  await menu(p, '申请甲', '通过'); await focused(approval.locator('.review-summary'))
  if (admin) {
    assert.equal(await approval.getByText('专精', { exact: true }).count(), 0)
    await choose(p, select, '专精')
  }
  console.log('  review', await bounds(p, approval)); await shot(p, name + '-approval')
  const approve = admin ? { method: 'PUT', p: '/admin/player/37/approve', query: { levelId: '2' } }
    : { method: 'PUT', p: '/cs/player/37/audit', body: { status: 'ACTIVE', rejectReason: '' } }
  f.rejectNext()
  await mutate(p, f, approve, null, () => click(btn(approval, '确认通过')))
  await p.getByText('夹具暂拒写入', { exact: true }).waitFor()
  assert.ok(await approval.isVisible())
  await mutate(p, f, approve, list, () => click(btn(approval, '确认通过')))
  await hidden(approval); await row(p, '回读37').getByText('正常', { exact: true }).waitFor()
  await row(p, '回读37').getByRole('img', { name: '认证打手' }).waitFor()
  await menu(p, '申请乙', '驳回'); await focused(reason); await reason.fill('资料待补充')
  const reject = admin ? { method: 'PUT', p: '/admin/player/38/reject', query: { reason: '资料待补充' } }
    : { method: 'PUT', p: '/cs/player/38/audit', body: { status: 'REJECTED', rejectReason: '资料待补充' } }
  await mutate(p, f, reject, list, () => click(btn(rejection, '确定驳回')))
  await hidden(rejection); await row(p, '回读38').getByText('已驳回', { exact: true }).waitFor()
  assert.equal(await row(p, '回读38').getByRole('img', { name: '认证打手' }).count(), 0)
  if (!admin) assert.ok(!f.calls.some(c => c.p.startsWith('/admin/')))
}

async function rules({ p, f, prefix, name }) {
  const list = routing + '/rules'
  await p.goto(origin + prefix + '/chat/routing')
  const source = row(p, '原备注'), form = dlg(p, '编辑分配规则'), add = dlg(p, '新增分配规则')
  await click(btn(source, '编辑'))
  await focused(form.getByRole('radio', { name: '指定商品', exact: true }))
  const remark = form.getByRole('textbox', { name: '备注' })
  assert.equal(await remark.inputValue(), '原备注')
  await form.getByText('未在首页的商品（ID 83）', { exact: true }).waitFor()
  console.log('  rule', await bounds(p, form)); await shot(p, name + '-rule')
  await remark.fill('不应提交')
  await p.keyboard.press('Escape'); await hidden(form); await focused(btn(source, '编辑'))
  await click(btn(source, '编辑'))
  assert.equal(await remark.inputValue(), '原备注')
  await click(form.getByText('默认规则', { exact: true }))
  await click(form.getByText('指定客服', { exact: true }))
  await click(btn(form, '保存规则'))
  await p.getByText('请选择客服或客服组', { exact: true }).waitFor()
  await choose(p, combo(form, '指定客服'), '值班甲 · 上班中')
  await click(form.locator('.el-switch'))
  await remark.fill('调整')
  assert.deepEqual(writes(f.calls), [])
  const single = { method: 'POST', p: list, body: { id: 41, matchType: 'DEFAULT', targetId: 0,
    assigneeType: 'CS', assigneeId: 7, enabled: 0, remark: '调整' } }
  f.rejectNext()
  await mutate(p, f, single, null, () => click(btn(form, '保存规则')))
  await p.getByText('夹具暂拒写入', { exact: true }).waitFor()
  assert.equal(await remark.inputValue(), '调整')
  await mutate(p, f, single, list, () => click(btn(form, '保存规则')))
  await hidden(form); await row(p, '回读:调整').waitFor()

  const opener = btn(p, '新增分配规则')
  await click(opener); await focused(add.getByRole('radio', { name: '指定商品', exact: true }))
  const product = combo(add, '选择商品')
  await product.fill('远程')
  await click(p.getByRole('option', { name: '远程商品（ID 86）', exact: true }))
  await choose(p, combo(add, '客服组'), '晚班组（上班 1/2）')
  await click(btn(add, '取消')); await hidden(add); await focused(opener)
  assert.equal(writes(f.calls).length, 2)
  await click(opener); await click(add.getByText('商品分类', { exact: true }))
  await click(btn(add, '保存规则'))
  await p.getByText('请至少选择一个分类', { exact: true }).waitFor()
  const tree = combo(add, '选择分类（可多选）')
  await openSelect(tree)
  for (const label of ['大分类', '小分类']) {
    const node = p.locator('.el-tree-node__content').filter({ has: p.getByText(label, { exact: true }) })
    await click(node.locator('.el-checkbox'))
  }
  await tree.press('Escape')
  await choose(p, combo(add, '客服组'), '晚班组（上班 1/2）')
  await add.getByRole('textbox', { name: '备注' }).fill('多分类')
  const batch = { method: 'POST', p: list + '/batch', body: { matchType: 'CATEGORY', targetIds: [52, 53],
    assigneeType: 'GROUP', assigneeId: 3, enabled: 1, remark: '多分类' } }
  await mutate(p, f, batch, list, () => click(btn(add, '保存规则')))
  await hidden(add); await row(p, '小分类').getByText('回读:多分类', { exact: true }).waitFor()
  await click(btn(row(p, '小分类'), '编辑')); await combo(form, '选择分类').waitFor()
  assert.equal(await combo(form, '选择分类（可多选）').count(), 0)
  await click(btn(form, '取消')); await hidden(form)

  await click(p.getByRole('tab', { name: '客服组', exact: true }))
  const group = p.getByRole('tabpanel', { name: '客服组' }).getByRole('row').filter({ has: p.getByText('晚班组', { exact: true }) })
  await click(btn(group, '编辑'))
  const groupForm = dlg(p, '编辑客服组')
  await groupForm.getByRole('textbox', { name: '客服组名称' }).fill('组草稿')
  await click(btn(groupForm, '取消')); await hidden(groupForm); await group.waitFor()
  await click(btn(group, '编辑'))
  const groupName=groupForm.getByRole('textbox', { name: '客服组名称' })
  await groupName.fill('   ')
  await click(btn(groupForm,'保存客服组'))
  await p.getByText('请输入客服组名称',{exact:true}).waitFor()
  await groupName.fill('  轮转组  ')
  const saveGroup={method:'POST',p:routing+'/groups',body:{id:3,name:'轮转组',leaderId:7,memberIds:[7,8],enabled:1,remark:'组备注'}}
  f.rejectNext()
  await mutate(p,f,saveGroup,null,()=>click(btn(groupForm,'保存客服组')))
  await p.getByText('夹具暂拒写入',{exact:true}).last().waitFor()
  assert.equal(await groupName.inputValue(),'  轮转组  ')
  await mutate(p,f,saveGroup,routing+'/groups',()=>click(btn(groupForm,'保存客服组')))
  await hidden(groupForm)
  await p.getByRole('tabpanel',{name:'客服组'}).getByRole('row')
    .filter({has:p.getByText('回读:轮转组',{exact:true})}).getByText('回读:轮转组',{exact:true}).waitFor()
  await click(p.getByRole('tab', { name: '评分统计' }))
  await p.getByText('最近评价内容', { exact: true }).waitFor()
  assert.equal(writes(f.calls).length, 5)
}

if (!process.argv[2]) throw Error('pass a local compiled admin dist directory')
const stop = await serveDist(path.resolve(process.argv[2]))
let browser
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  console.log('Chromium', browser.version(), '(loopback fixtures only)')
  const cases = [['pc', 1440, 900, 'default'], ['h5', 320, 690, 'dark'], ['narrow', 280, 620, 'neumorphism']]
  for (const [layout, width, height, theme] of cases) {
    const h5 = layout !== 'pc', prefix = h5 ? '/h5' : ''
    const device = { newContext: opts => browser.newContext({ ...(h5 ? devices['Pixel 5'] : {}), ...opts,
      viewport: { width, height }, deviceScaleFactor: 1 }) }
    for (const [kind, role, scenario] of [['players', 'admin'], ['rules', 'admin'], ['players', 'cs'],
      ['guard', 'cs'], ['guard', 'admin', 'permission-denied']]) {
      const name = [layout, kind, role].join('-')
      if (process.argv[3] && !name.includes(process.argv[3])) continue
      const f = playerRoutingFixture()
      const { page: p, ctx, issues } = await session(device, { h5, theme, reduced: layout === 'narrow',
        auth: role, scenario, override: f.override })
      if (h5) touchPages.add(p)
      console.log('RUN', name, width + 'x' + height, theme)
      try {
        if (kind === 'guard') {
          await p.goto(origin + prefix + '/chat/routing')
          await p.waitForURL(origin + prefix + '/403')
          await p.getByRole('heading', { name: '403', exact: true }).waitFor()
          assert.ok(!f.calls.some(c => c.p.startsWith(routing)))
        } else await (kind === 'players' ? players : rules)({ p, f, prefix, role, name })
        assert.deepEqual([...issues], [])
        await expectShellTheme(p, h5, theme)
        console.log('PASS', name)
      } catch (e) {
        console.error('FAIL', name, 'issues:', [...issues], 'last calls:', JSON.stringify(f.calls.slice(-3)))
        await shot(p, 'failure-' + name); throw e
      } finally { await ctx.close() }
    }
  }
} finally { await browser?.close(); await stop() }
