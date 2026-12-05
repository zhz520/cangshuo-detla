import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import path from 'node:path'
import { serveDist, origin, session } from './admin-routes-browser-fixture.mjs'
const { chromium } = await import(process.env.QA_PLAYWRIGHT_MODULE || '../../deploy/qa/node_modules/playwright-core/index.mjs')
const dist = path.resolve(process.env.ADMIN_DIST || 'delta-admin-ui/dist')
const html = await readFile(path.join(dist, 'index.html'), 'utf8')
const entry = html.match(/<script type="module"[^>]+src="([^"]+)"/)?.[1]
assert.ok(entry?.startsWith('/assets/'))
assert.ok(html.indexOf('id="admin-boot"') < html.indexOf('<script src="/admin-boot.js"') &&
  html.indexOf('<script src="/admin-boot.js"') < html.indexOf('<script type="module"'))
const close = await serveDist(dist)
const browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE, headless: true })
const login = (mobile) => mobile ? '/h5/login' : '/login'
try {
  for (const mobile of [false, true]) {
    for (const theme of ['light', 'dark', 'frost']) {
      const ctx = await browser.newContext({ viewport:{width:mobile ? 390 : 1440,height:844}, reducedMotion:'reduce' })
      const page = await ctx.newPage()
      const errors=[]
      page.on('pageerror', e=>errors.push(e.name))
      await ctx.addInitScript(({ key, skin }) => localStorage.setItem(key,skin), {
        key:mobile?'delta:staff-h5:theme':'delta:admin:theme',skin:theme
      })
      await ctx.route('**/api/**', route => route.fulfill({ json:{code:200,data:{id:'default'}} }))
      let release
      const wait=new Promise(resolve=>{release=resolve})
      await page.route('**'+entry,async route=>{await wait;await route.continue()})
      try {
        await page.goto(origin+(mobile ? '/h5':'/'), {waitUntil:'commit'})
        await page.locator('#admin-boot .boot-panel').first().waitFor()
        await page.locator('html[data-boot-theme="'+theme+'"]').waitFor({state:'attached'})
        const layout=await page.evaluate(()=>({
          scroll: document.documentElement.scrollWidth, width: innerWidth,
          footer: getComputedStyle(document.querySelector('#admin-boot footer')).display,
          nav: getComputedStyle(document.querySelector('#admin-boot nav')).display
        }))
        assert.ok(layout.scroll<=layout.width+1)
        assert.equal(layout.footer==='flex',mobile)
        assert.equal(layout.nav==='none',mobile)
      } finally {release()}
      await page.waitForURL(url => url.pathname === login(mobile))
      await page.locator('#admin-boot').waitFor({state:'detached'})
      assert.deepEqual(errors,[])
      await ctx.close()
    }
  }
  for (const persistent of [false,true]) {
    const ctx=await browser.newContext({ viewport:{width:390,height:844} })
    await ctx.route('**/api/**', route=>route.fulfill({json:{code:200,data:{}}}))
    const page=await ctx.newPage()
    let hits=0,docs=0
    page.on('request',r=>{if(r.isNavigationRequest())docs++})
    await page.route('**'+entry,route=>(hits++===0||persistent)?
      route.fulfill({status:404, contentType:'text/javascript', body:''}):route.continue())
    await page.goto(origin+'/h5/login',{waitUntil:'commit'})
    if (persistent) {
      await page.locator('#admin-boot .boot-recovery').waitFor({timeout:16000})
      assert.equal(await page.locator('#admin-boot-home').getAttribute('href'),'/h5/dashboard')
      assert.equal(await page.locator('#admin-boot-reload').isVisible(),true)
    } else {
      await page.locator('input[type=password]').waitFor()
      await page.locator('#admin-boot').waitFor({state:'detached'})
    }
    assert.equal(hits,2)
    assert.equal(docs,2)
    await ctx.close()
  }
  for (const persistent of [false,true]) {
    const {ctx,page}=await session(browser,{expectedAssetFailure:(p,status)=>status===404 && p.startsWith('/assets/ProductForm-')})
    let docs=0, hits=0
    page.on('request',r=>{if(r.isNavigationRequest())docs++})
    await page.route('**/assets/ProductForm-*.js',route=>(++hits && (docs===1||persistent))?
      route.fulfill({status:404,contentType:'text/javascript',body:''}):route.fallback())
    await page.goto(origin+'/product/create',{waitUntil:'commit'})
    if (persistent) {
      await page.locator('.app-route-error').waitFor()
      assert.equal(await page.getByRole('link',{name:'返回工作台'}).getAttribute('href'),'/dashboard')
      assert.equal(await page.getByRole('button',{name:'立即刷新'}).isVisible(),true)
    } else await page.getByPlaceholder('请输入商品名称').waitFor()
    assert.ok(hits>=2) // Vite can preload and import the same URL in one document.
    assert.equal(docs,2)
    await ctx.close()
  }
  console.log('PASS: PC + H5 × 3 boot themes; one reload on missing entry/route chunk and useful recovery for persistent 404')
} finally { await browser.close(); await close() }
