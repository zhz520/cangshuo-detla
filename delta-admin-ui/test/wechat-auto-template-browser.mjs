// Build the UI first, then: node test/wechat-auto-template-browser.mjs <dist-dir>
// QA_PLAYWRIGHT_MODULE may be a shared installation's file: URL.
import assert from 'node:assert/strict'
import path from 'node:path'
import { access } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'
const { chromium } = await import(process.env.QA_PLAYWRIGHT_MODULE || 'playwright')
const dist = path.resolve(process.argv[2] || fileURLToPath(new URL('../dist', import.meta.url)))
await access(path.join(dist, 'index.html'))

// No listening server, proxy or backend. Fulfill the built SPA and every API
// response inside a fresh browser context; never forward unknown traffic.
const origin = 'http://127.0.0.1:31781'
const entry = '/wechat/accounts'
const base = '/api/admin/wechat/accounts'
const accounts = ['a', 'b'].map(id => ({
  id, appId: 'fixture-' + id, name: 'Fixture ' + id.toUpperCase(), mode: 'OPEN_PLATFORM', enabled: true
}))
const shell = new Map([
  ['/api/cs/permissions', ['system.manage']],
  ['/api/admin/platform/features', [{ id: 'official_wechat_notifications', enabled: true, entitled: true }]],
  ['/api/system/config/site', {}], ['/api/system/config/theme', {}], ['/api/workbench/summary', {}],
  ['/api/admin/wechat/custom-copy', { customCopy: {} }], ['/api/admin/wechat/notifications', []],
  [base, accounts], ['/api/admin/wechat/notification-sender', { mode: 'AUTO', accountId: 'a', candidates: accounts }]
])
const pendingTitle = '正在后台配置模板，关闭页面不影响处理'
const attentionTitle = 'Fixture B needs attention'
const reason = 'Fixture B missing a library template'
function readiness(id, status) {
  const ready = status === 'DONE'
  return {
    templateSetup: status === 'ATTENTION'
      ? { status, message: attentionTitle, issues: [{ role: 'ADMIN', scenario: 'new_order', reason }] }
      : { status },
    templates: [{ role: 'ADMIN', scenario: 'new_order', configured: ready, enabled: ready,
      status: ready ? 'READY' : 'TEMPLATE_MISSING', templateId: ready ? id + '-template' : '' }]
  }
}

async function withFixturePage(browser, pathname, api, run, shellReads = shell) {
  const context = await browser.newContext({ serviceWorkers: 'block', viewport: { width: 1440, height: 960 } })
  const page = await context.newPage()
  page.setDefaultTimeout(12000)
  const errors = []
  page.on('pageerror', e => errors.push(e.message))
  await context.addInitScript(() => {
    localStorage.setItem('delta_admin_token', 'local-fixture')
    localStorage.setItem('delta_admin_user', JSON.stringify({ role: 'admin', username: 'fixture' }))
  })
  await context.routeWebSocket('**/*', ws => ws.close())
  await context.route('**/*', async route => {
    const req = route.request(), url = new URL(req.url()), p = url.pathname
    try {
      assert.equal(url.origin, origin, 'off-origin request blocked')
      if (p.startsWith('/api/')) {
        const data = req.method() === 'GET' && shellReads.has(p) ? shellReads.get(p) : await api(p, req)
        return await route.fulfill({ json: { code: 200, data } })
      }
      assert.equal(req.method(), 'GET', 'unexpected write: ' + p)
      const file = path.resolve(dist, '.' + ((p === pathname || p === entry) ? '/index.html' : decodeURIComponent(p)))
      assert.ok(file.startsWith(dist + path.sep), 'invalid asset path')
      await route.fulfill({ path: file })
    } catch (e) {
      errors.push(req.method() + ' ' + p + ': ' + e.message)
      await route.abort()
    }
  })
  try {
    await run(page)
    assert.deepEqual(errors, [])
  } catch (error) {
    if (errors.length) console.error(errors)
    throw error
  } finally { await context.close() }
}

async function exercise(browser, switchDuringPoll) {
  const reads = { a: 0, b: 0 }
  let releaseOld
  const holdOld = new Promise(resolve => { releaseOld = resolve })
  async function accountApi(p, req) {
    assert.equal(req.method(), 'GET', 'unexpected write: ' + p)
    const match = /^\/api\/admin\/wechat\/accounts\/(a|b)\/(templates|readiness)$/.exec(p)
    assert.ok(match, 'unmocked API: ' + p)
    const [, id, resource] = match
    if (resource === 'templates') return [{ templateId: id + '-template', title: id + '-catalog' }]
    const seq = ++reads[id]
    if (switchDuringPoll && id === 'a' && seq === 2) await holdOld
    return readiness(id, seq === 1 ? 'PENDING' : id === 'a' ? 'DONE' : 'ATTENTION')
  }
  await withFixturePage(browser, entry, accountApi, async page => {
    const panel = page.getByRole('tabpanel', { name: '模板与场景配置' })
    const title = text => panel.getByText(text, { exact: true }).waitFor()
    try {
      await page.goto(origin + entry)
      await title(pendingTitle)
      if (switchDuringPoll) {
        // The first read has rendered; the timer-driven second read is held
        // until B reaches its terminal state. No refresh, retry or save click.
        if (reads.a < 2) await page.waitForRequest(origin + base + '/a/readiness')
        await page.getByRole('row').filter({ hasText: 'Fixture B' }).getByRole('button', { name: '管理' }).click()
        await page.locator('.account-summary').getByText('Fixture B', { exact: true }).waitFor()
        await title(pendingTitle)
        await title(attentionTitle)
        await panel.getByText(reason, { exact: false }).waitFor()
        const oldDelivered = page.waitForEvent('requestfinished', { predicate: req => req.url() === origin + base + '/a/readiness' })
        releaseOld()
        await oldDelivered
        await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))))
        await title(attentionTitle)
        assert.ok(await panel.getByText(reason, { exact: false }).isVisible())
        assert.ok(await panel.getByText('缺模板', { exact: true }).isVisible())
        assert.equal(await panel.getByText('a-template', { exact: true }).count(), 0)
        await page.getByRole('tab', { name: '公众号模板库' }).click()
        const catalog = page.getByRole('tabpanel', { name: '公众号模板库' })
        await catalog.getByText('b-template', { exact: true }).waitFor()
        assert.equal(await catalog.getByText('a-template', { exact: true }).count(), 0)
      } else {
        await title('模板配置完成')
        const row = panel.getByRole('row').filter({ hasText: 'a-template' })
        await row.getByText('映射就绪', { exact: true }).waitFor()
      }
      assert.deepEqual(reads, { a: 2, b: switchDuringPoll ? 2 : 0 })
    } finally { releaseOld() }
  })
  console.log('PASS:', switchDuringPoll ? 'B PENDING → ATTENTION; late A result isolated' : 'A PENDING → DONE; mapping ready', reads, 'GET only')
}

async function repairConfirmation(browser) {
  const writes=[]
  const scope='ADMIN:new_order', revision='scheme:2'
  await withFixturePage(browser,entry,async (p,req)=>{
    if(p===base+'/a/templates/provision') {
      assert.equal(req.method(),'POST'); writes.push(req.postDataJSON()); return {status:'PENDING'}
    }
    if(p===base+'/a/templates') return []
    assert.equal(p,base+'/a/readiness')
    const data=readiness('a','ATTENTION')
    data.templateSetup.revisions={[scope]:revision}
    data.templateSetup.issues[0].code='RECEIPT_NOT_IN_CATALOG'
    data.authoritySchemes=[{role:'ADMIN',scenario:'new_order',mappingMode:'SEMANTIC',revision,version:2}]
    return data
  },async page=>{
    await page.goto(origin+entry)
    const button=page.getByRole('button',{name:'补建模板',exact:true})
    await button.click()
    const dialog=page.locator('.el-message-box').filter({hasText:'补建缺失模板'})
    await dialog.getByRole('button',{name:'取消'}).click()
    assert.deepEqual(writes,[])
    await button.click()
    await Promise.all([page.waitForResponse(origin+base+'/a/templates/provision'),dialog.getByRole('button',{name:'确认补建'}).click()])
    assert.deepEqual(writes,[{action:'REBUILD_MISSING',role:'ADMIN',scenario:'new_order',revision}])
  })
  console.log('PASS: explicit per-account repair; cancel makes no request, confirm posts the selected revision once')
}

async function displayPreference(browser) {
  const item={templateId:'tmpl-seven',title:'新订单',content:'产品：{{thing7.DATA}}\n金额：{{amount9.DATA}}',priorityDisplayOverride:''}
  const writes=[]
  await withFixturePage(browser,entry,async (p,req)=>{
    if(p===base+'/a/templates/tmpl-seven/display-field'){
      assert.equal(req.method(),'PUT')
      item.priorityDisplayOverride=req.postDataJSON().fieldKey;writes.push(item.priorityDisplayOverride);return null
    }
    assert.equal(req.method(),'GET')
    if(p===base+'/a/templates') return [item]
    assert.equal(p,base+'/a/readiness')
    return {templates:[{role:'ADMIN',scenario:'new_order',templateId:item.templateId,enabled:true,configured:true,status:'READY',fields:{thing7:'productName',amount9:'orderAmount'}}],
      authoritySchemes:[{role:'ADMIN',scenario:'new_order',priorityDisplaySource:'productName'}],templateSetup:{status:'DONE'}}
  },async page=>{
    const open=async()=>{await page.goto(origin+entry);await page.getByRole('tab',{name:'公众号模板库'}).click()}
    await open()
    const cell=page.getByRole('cell').filter({has:page.getByRole('combobox',{name:'优先展示字段'})})
    const choose=async label=>{
      await cell.locator('.el-select__wrapper').click()
      await page.getByRole('option',{name:label,exact:true}).click()
    }
    await cell.getByText('继承授权中心：产品',{exact:true}).waitFor()
    await choose('金额（amount9）')
    await cell.getByText('金额（amount9）',{exact:true}).waitFor()
    await open()
    await cell.getByText('金额（amount9）',{exact:true}).waitFor()
    await choose('继承授权中心：产品')
    await cell.getByText('继承授权中心：产品',{exact:true}).waitFor()
    assert.deepEqual(writes,['amount9',''])
  })
  console.log('PASS: inherited display preference, override persisted, restored inheritance; no WeChat request')
}

async function recoverMissingTemplate(browser) {
  const scope='ADMIN:new_order', revision='scheme:5', reason='原回执不在当前目录'
  const wrong={templateId:'wrong-variant',title:'订单通知',content:'状态：{{thing2.DATA}}'}
  const match={templateId:'current-variant',title:'订单通知',content:'订单金额：{{amount4.DATA}}'}
  let ready=false
  const writes=[]
  await withFixturePage(browser,entry,async(p,req)=>{
    if(p===base+'/a/templates' && req.method()==='PUT') {
      writes.push(req.postDataJSON())
      ready=true
      return null
    }
    assert.equal(req.method(),'GET')
    if(p===base+'/a/templates') return [wrong,match]
    assert.equal(p,base+'/a/readiness')
    return {
      templates:[{role:'ADMIN',scenario:'new_order',templateId:ready?match.templateId:'removed-variant',
        configured:true,enabled:true,status:ready?'READY':'CATALOG_MISSING',fields:ready?{amount4:'orderAmount'}:{thing1:'message'}}],
      templateSetup:{status:'ATTENTION',revisions:{[scope]:revision},issues:[{role:'ADMIN',scenario:'new_order',code:'RECEIPT_NOT_IN_CATALOG',reason}]},
      authoritySchemes:[{role:'ADMIN',scenario:'new_order',mappingMode:'SEMANTIC',revision,version:5,name:'订单通知',
        fieldSuggestions:[{label:'订单金额',type:'amount',source:'orderAmount'}]}]
    }
  },async page=>{
    await page.goto(origin+entry)
    const panel=page.getByRole('tabpanel',{name:'模板与场景配置'})
    await panel.getByText(reason,{exact:false}).waitFor()
    await panel.getByRole('button',{name:'换模板',exact:true}).click()
    const dialog=page.getByRole('dialog',{name:'编辑模板映射'})
    await dialog.getByText('订单通知 · current-variant',{exact:true}).waitFor()
    assert.deepEqual(writes,[])
    await dialog.getByRole('button',{name:'保存映射',exact:true}).click()
    await panel.getByText('映射就绪',{exact:true}).waitFor()
    assert.equal(await panel.getByText(reason,{exact:false}).count(),0)
    assert.equal(await panel.getByRole('button',{name:'补建模板',exact:true}).count(),0)
    assert.equal(writes.length,1)
    assert.equal(writes[0].templateId,match.templateId)
    assert.deepEqual(writes[0].fields,{amount4:'orderAmount'})
  })
  console.log('PASS: missing mapping suggests the unique compatible account template; save removes stale repair issue')
}
// All writes below terminate at the in-memory fixture, including the copy edit.
async function oneClickAndManualCopy(browser, mode) {
  const selected = { ...accounts[0], mode, secretConfigured: mode === 'DIRECT' }
  const reads = new Map(shell).set(base, [selected])
  const writes = []
  let configured = false
  await withFixturePage(browser, entry, async (p, req) => {
    if (p === base + '/a/templates/provision' && req.method() === 'POST') {
      writes.push('provision'); configured = true; return {status:'DONE'}
    }
    if (p === '/api/admin/wechat/custom-copy' && req.method() === 'PUT') {
      const data = req.postDataJSON()
      assert.deepEqual(data.customCopy, {'ADMIN:new_order':'测试通知 {orderNo}'})
      writes.push('copy'); reads.set(p, data); return data
    }
    assert.equal(req.method(), 'GET')
    if (p === base + '/a/templates') return [{templateId:'a-template',title:'测试模板',content:'单号：{{character_string1.DATA}}'}]
    assert.equal(p, base + '/a/readiness')
    const data = readiness('a', configured ? 'DONE' : 'NOT_STARTED')
    Object.assign(data.templates[0], {key:'ADMIN:new_order', fields:{character_string1:'orderNo'}})
    data.templates.push({key:'CS:staff_review',role:'CS',scenario:'staff_review',configured:false,
      required:false,enabled:false,status:'OPTIONAL'})
    return data
  }, async page => {
    await page.goto(origin + entry)
    await page.getByRole('button',{name:'一键自动配置模板'}).click()
    const panel = page.getByRole('tabpanel',{name:'模板与场景配置'})
    await panel.getByText('映射就绪',{exact:true}).waitFor()
    await panel.getByRole('button',{name:'编辑映射',exact:true}).click()
    const mapping = page.getByRole('dialog',{name:'编辑模板映射'})
    await mapping.getByRole('button',{name:'取消',exact:true}).click()
    await panel.getByRole('row').filter({hasText:'映射就绪'}).getByRole('button',{name:'编辑文案',exact:true}).click()
    const copy = page.getByRole('dialog',{name:'编辑个性化通知文案'})
    await copy.locator('textarea').fill('测试通知 {orderNo}')
    await copy.getByRole('button',{name:'保存文案',exact:true}).click()
    await panel.getByText('测试通知 {orderNo}',{exact:true}).waitFor()
    await panel.getByText('全部 · 必选已就绪 1/1',{exact:true}).waitFor()
    await panel.getByText('可选 1',{exact:true}).click()
    await panel.getByRole('button',{name:'配置映射',exact:true}).click()
    await page.getByRole('dialog').getByRole('button',{name:'取消',exact:true}).click()
    await panel.getByText('待处理 0',{exact:true}).click()
    assert.equal(await panel.getByRole('button',{name:'配置映射',exact:true}).count(),0)
    assert.deepEqual(writes, ['provision','copy'])
  }, reads)
  console.log('PASS:', mode, 'one-click setup, manual copy and optional review mapping/filter')
}

async function notificationSwitch(browser) {
  // The legacy scalar is no longer editable in SysConfig. Follow the actual
  // admin entry, then verify cancel, save and read-back on the sender resource.
  const senderPath = '/api/admin/wechat/notification-sender'
  const reads = new Map(shell)
  const sender = { mode: 'AUTO', accountId: 'a', candidates: accounts }
  reads.set(senderPath, sender)
  reads.set('/api/system/config/list', [
    { id: 41, configKey: 'wechat.official.app_id', configName: '公众号 AppID', configValue: 'fixture-a', valueType: 'text' },
    { id: 42, configKey: 'wechat.official.enabled', configName: '公众号模板通知', configValue: 'auto', valueType: 'select' }
  ])
  reads.set(base + '/a/readiness', readiness('a', 'DONE'))
  reads.set(base + '/a/templates', [{ templateId: 'a-template', title: 'a-catalog' }])
  const writes = []
  await withFixturePage(browser, '/system/config', async (p, req) => {
    assert.equal(p, senderPath)
    assert.equal(req.method(), 'PUT')
    const body = req.postDataJSON()
    writes.push(body)
    Object.assign(sender, body, { status: body.mode === 'DISABLED' ? 'DISABLED' : 'ACTIVE' })
    return sender
  }, async page => {
    await page.goto(origin + '/system/config?tab=login')
    const link = page.getByRole('button', { name: '前往公众号与通知管理' })
    await link.waitFor()
    assert.equal(await page.getByRole('combobox', { name: '公众号模板通知' }).count(), 0)
    await link.click()
    await page.waitForURL(origin + entry)
    const toggle = page.getByRole('switch', { name: '启用公众号业务通知' })
    const dialog = page.getByRole('dialog', { name: '停用公众号业务通知' })
    await page.locator('.el-switch').filter({ has: toggle }).click()
    await dialog.getByRole('button', { name: '取消' }).click()
    assert.deepEqual(writes, [])
    for (const mode of ['DISABLED', 'AUTO']) {
      const saved = page.waitForResponse(r => r.url() === origin + senderPath && r.request().method() === 'PUT')
      await page.locator('.el-switch').filter({ has: toggle }).click()
      if (mode === 'DISABLED') await dialog.getByRole('button', { name: '确定' }).click()
      await saved
      await page.reload()
      await toggle.waitFor({ state: 'attached' })
      assert.equal(await toggle.isChecked(), mode === 'AUTO')
      assert.equal(await page.getByRole('combobox', { name: '业务通知发件号' }).isDisabled(), mode === 'DISABLED')
    }
    assert.deepEqual(writes, [{ mode: 'DISABLED' }, { mode: 'AUTO' }])
  }, reads)
  console.log('PASS: SysConfig links to Accounts; cancel does not write; DISABLED/AUTO persist after reload; no config batch write')
}

const browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
try {
  await exercise(browser, false)
  await exercise(browser, true)
  await repairConfirmation(browser)
  await recoverMissingTemplate(browser)
  await displayPreference(browser)
  for (const mode of ['DIRECT','OPEN_PLATFORM']) await oneClickAndManualCopy(browser, mode)
  await notificationSwitch(browser)
} finally { await browser.close() }
