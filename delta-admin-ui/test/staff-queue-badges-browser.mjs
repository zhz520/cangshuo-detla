// Real shells, isolated HTTP responses. No backend or WebSocket connection.
import assert from 'node:assert/strict'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { ok, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'

const mod = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(mod) ? pathToFileURL(mod).href : mod)
const stop = await serveDist(path.resolve(process.argv[2] || fileURLToPath(new URL('../dist', import.meta.url))))
const kinds = ['IDENTITY','REFUND','COMPLAINT','ENROLLMENT','WITHDRAW','DEPOSIT_REFUND','RELAY','REPLACE','GRAB_RISK','CHAT']
const titles = ['实名审核','退款审批','投诉处理','打手管理','提现管理','押金退款','履约审核','抢单风控','在线回复']
let browser
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  for (const [width, h5, restricted] of [[1280,false,false],[320,true,false],[390,true,false],[320,false,true],[390,true,true]]) {
    let active = 1, writes = 0, reads = 0, deny = true
    const allowed = restricted ? ['withdraw.review'] : ['*', 'order.refund']
    const { page, ctx, issues } = await session(browser, { auth: restricted ? 'cs' : 'admin', h5, theme: width===390 ? 'dark' : 'default', reduced:width===320, override({ pathname, method }) {
      if (pathname === '/cs/permissions') return ok(allowed)
      if (pathname === '/admin/platform/features') return ok([{ id:'identity_verification', enabled:true, entitled:true }])
      if (pathname === '/cs/deposit-refunds/list') return ok({ records: active ? [{id:13601, status:'PENDING', amount:1, playerName:'测试', playerId:7}] : [], total:active })
      if (pathname === '/cs/deposit-refunds/13601/review') {
        assert.equal(method, 'PUT'); writes++
        if (deny) { deny = false; return { status:200, body:{code:409,msg:'夹具模拟拒绝'} } }
        active = 0; return ok(null)
      }
      if (pathname === '/workbench/summary') {
        reads++
        return ok({ categories: kinds.map(kind => ({kind, pending:kind === 'DEPOSIT_REFUND' ? active : 1, unread:0})),
          chatUnread:7, chatUnreadSessions:2, pendingIdentityReviewCount:1, systemUnread:0 })
      }
    } })
    try {
      const at = p => origin + (h5 ? '/h5' : '') + p
      await page.setViewportSize({width,height:850})
      await page.goto(at(h5 ? '/dashboard' : '/deposit-refunds'))
      if (!h5) {
        if (width < 1024) await page.getByRole('button',{name:'打开导航'}).click()
        const nav = page.getByRole('navigation',{name:'主导航'}).filter({visible:true}).last()
        if (restricted) {
          const finance = nav.locator('.el-sub-menu__title').filter({hasText:'结算与统计'})
          if (!await finance.evaluate(el => el.parentElement.classList.contains('is-opened'))) await finance.click()
          await nav.getByRole('menuitem',{name:/押金退款/}).locator('.nav-dot').waitFor()
          assert.equal(await nav.getByText('提现管理',{exact:true}).count(),0)
          assert.equal(await nav.getByText('抢单风控',{exact:true}).count(),0)
        } else {
          for (const [group, labels] of [['用户与隐私',[0]],['订单与售后',[1,2,6]],['打手与审核',[3]],['结算与统计',[4,5]],['经营分析与风控',[7]],['客服服务',[8]]]) {
            const parent = nav.locator('.el-sub-menu__title').filter({hasText:group})
            if (!await parent.evaluate(el => el.parentElement.classList.contains('is-opened'))) await parent.click()
            for (const index of labels) {
              const label = nav.locator('.el-menu-item').filter({hasText:titles[index]}).locator('.nav-dot')
              await label.waitFor(); assert.equal(await label.innerText(),[6,8].includes(index)?'2':'1',titles[index])
            }
          }
          await page.getByRole('button',{name:'收起导航'}).click()
          await nav.locator('.nav-dot.compact').first().waitFor()
        }
      } else {
        const count = page.locator('.h5-bottom-nav button[aria-label^="待办"] .nav-unread')
        const expectCount = async (n, timeout = 5000) => { await page.waitForFunction(n => (document.querySelector('.h5-bottom-nav button[aria-label^="待办"] .nav-unread')?.textContent || '') === String(n),n,{timeout}) }
        await expectCount(restricted?1:9,20000)
        const bottom = page.getByRole('navigation',{name:'H5 快捷导航'})
        const msg = bottom.getByRole('button',{name:/消息/}).locator('.nav-unread')
        if (restricted) assert.equal(await msg.count(),0)
        else {
          assert.equal(await msg.innerText(),'2')
          assert.equal(await page.locator('.status-grid button').filter({hasText:'投诉处理'}).locator('strong').innerText(),'1')
          await page.getByRole('link', {name:'全部功能', exact:true}).first().click()
          await page.waitForURL(at('/modules'))
          for (const label of ['投诉处理','实名审核','退款审批','打手管理','提现管理','押金退款','履约审核','抢单风控','在线回复']) {
            const b = page.getByRole('link',{name:new RegExp(label)}).getByText(['履约审核','在线回复'].includes(label)?'2':'1',{exact:true})
            await b.waitFor(); assert.equal(await b.innerText(),['履约审核','在线回复'].includes(label)?'2':'1',label)
            assert.ok(await b.evaluate(el => {const r=el.getBoundingClientRect(),p=el.closest('a').getBoundingClientRect();return r.left>=p.left && r.right<=p.right+1}),label+' clipping')
          }
        }
        if (restricted) {
          await page.goto(at('/modules'))
          assert.equal(await page.getByRole('link',{name:/抢单风控/}).count(),0)
        }
        assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
        await page.getByRole('link',{name:/押金退款/}).click()
        await page.waitForURL(at('/deposit-refunds'))
        await page.getByRole('button',{name:'驳回',exact:true}).first().click()
        const dialog = page.getByRole('dialog',{name:'驳回押金退款'})
        await dialog.locator('textarea').fill('夹具驳回')
        await dialog.getByRole('button',{name:'确认驳回'}).click()
        await page.getByText('夹具模拟拒绝',{exact:true}).first().waitFor()
        await expectCount(restricted?1:9)
        await dialog.getByRole('button',{name:'确认驳回'}).click()
        await expectCount(restricted?'':8)
        assert.equal(writes,2)
        active = 1
        await page.evaluate(()=>document.dispatchEvent(new Event('visibilitychange')))
        await expectCount(restricted?1:9)
        // Simulate the session revocation signal while this page remains mounted.
        await page.evaluate(()=>{localStorage.removeItem('delta_admin_token');window.dispatchEvent(new Event('staff:session-changed'))})
        await count.waitFor({state:'detached',timeout:2000})
        assert.equal(await msg.count(),0)
      }
      assert.ok(reads>0)
      assert.deepEqual([...issues].filter(s=>!s.includes('夹具模拟拒绝')),[])
      console.log('PASS',width,h5?'H5':'PC',restricted?'restricted CS':'admin',{reads,writes})
    } catch (error) {
      console.error({ width, h5, restricted, reads, writes, path:new URL(page.url()).pathname, visible:await page.evaluate(()=>document.visibilityState),
        account:await page.locator('.h5-bottom-nav button[aria-label^="待办"] .nav-unread').allTextContents(), issues:[...issues] })
      throw error
    } finally { await ctx.close() }
  }
  // Use real same-origin storage events between tabs. A delayed A response must never restore A's counts.
  let stale, started
  const startedPromise = new Promise(resolve => { started = resolve })
  let holdNext = false
  const { ctx, page, issues } = await session(browser, { auth:'anonymous', h5:true, override:async ({pathname,req}) => {
    const second = req.headers().authorization === 'Bearer fixture-B'
    if (pathname === '/cs/permissions') return ok(['withdraw.review'])
    if (pathname === '/workbench/summary') {
      if (holdNext && !second) { holdNext=false; started(); await new Promise(resolve => { stale=resolve }) }
      return ok({categories:[{kind:'DEPOSIT_REFUND',pending:second?2:19,unread:0}], chatUnreadSessions:0})
    }
  } })
  try {
    await ctx.addInitScript(() => {
      if (location.origin !== 'null' && !localStorage.getItem('badge-fixture-boot')) {
        localStorage.setItem('badge-fixture-boot','1')
        localStorage.setItem('delta_admin_token','fixture-A')
        localStorage.setItem('delta_admin_user',JSON.stringify({role:'cs',adminId:101}))
      }
    })
    await page.goto(origin+'/h5/deposit-refunds')
    const count = n => page.waitForFunction(n => document.querySelector('.h5-bottom-nav button[aria-label^="待办"] .nav-unread')?.textContent === String(n),n,{timeout:15000})
    await count(19)
    const other = await ctx.newPage()
    await other.goto(origin+'/vite.svg')
    await page.bringToFront()
    holdNext=true
    await page.evaluate(()=>document.dispatchEvent(new Event('visibilitychange')))
    await Promise.race([startedPromise, new Promise((_,reject)=>{ const t=setTimeout(()=>reject(Error('old read not started')),7000); t.unref() })])
    await other.evaluate(()=>{
      localStorage.setItem('delta_admin_user',JSON.stringify({role:'cs',adminId:102}))
      localStorage.setItem('delta_admin_token','fixture-B')
    })
    await count(2)
    stale()
    await count(2)
    await other.evaluate(()=>{localStorage.removeItem('delta_admin_user');localStorage.removeItem('delta_admin_token')})
    await page.getByRole('textbox',{name:'用户名'}).waitFor({timeout:20000})
    assert.equal(new URL(page.url()).pathname,'/h5/login')
    assert.equal(await page.locator('.h5-bottom-nav button[aria-label^="待办"] .nav-unread').count(),0)
    assert.deepEqual([...issues].filter(s=>!s.includes('Request has been disposed') && !s.includes('Requesting frame has been detached')),[])
    console.log('PASS cross-tab A -> B during A read -> logged out; no stale badges')
  } finally { stale?.(); await ctx.close() }
} finally { await browser?.close(); await stop() }
