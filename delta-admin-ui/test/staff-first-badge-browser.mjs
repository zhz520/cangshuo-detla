// Two independent cold shells: exercise the first numeric paint, not just eventual consistency.
import assert from 'node:assert/strict'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { ok, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'
const mod = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(mod) ? pathToFileURL(mod).href : mod)
const stop = await serveDist(path.resolve(process.argv[2] || fileURLToPath(new URL('../dist', import.meta.url))))
let browser
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  for (const h5 of [false, true]) for (const slow of ['features', 'summary']) {
    let release
    const gate = new Promise(resolve => { release = resolve })

    const { page, ctx, issues } = await session(browser, { h5, override: async ({pathname}) => {
      const type = {'/workbench/summary':'summary', '/admin/platform/features':'features'}[pathname]
      if (!type) return
      if (slow === type) await gate
      return type === 'features' ? ok([{id:'identity_verification', enabled:true}]) :
        ok({categories:[{kind:'IDENTITY',pending:5},{kind:'REFUND',pending:2}],systemUnread:0})
    } })
    try {
      const selector = h5 ? '.h5-bottom-nav button[aria-label^="待办"]' : 'button[title="待办中心"]'
      const fastPath = slow === 'features' ? '/api/workbench/summary' : '/api/admin/platform/features'
      const blocked = page.waitForRequest(r => new URL(r.url()).pathname === (slow === 'features' ? '/api/admin/platform/features' : '/api/workbench/summary'))
      const fast = page.waitForResponse(r => new URL(r.url()).pathname === fastPath)
      await page.goto(origin + (h5 ? '/h5' : '') + '/refund', {waitUntil:'domcontentloaded'})
      const button = page.locator(selector)
      await Promise.all([blocked, fast, button.waitFor()])
      await page.evaluate(() => new Promise(done => requestAnimationFrame(() => requestAnimationFrame(done))))
      const label = await button.getAttribute('aria-label')
      assert.equal(await button.locator('.nav-unread,.task-badge').count(),0, 'published partial count before '+slow+' resolved: '+label)
      assert.doesNotMatch(label, /\d+项提醒/, 'unknown is not zero')
      assert.equal(await button.getAttribute('aria-busy'),'true')
      release()
      await page.waitForFunction(selector => document.querySelector(selector)?.getAttribute('aria-label')?.includes('7项提醒'),selector)
      assert.notEqual(await button.getAttribute('aria-busy'),'true')
      assert.deepEqual([...issues],[])
      console.log('PASS first published count: 7, no partial or false zero;', h5 ? 'H5':'PC', 'delayed', slow)
    } finally { release(); await ctx.close() }
  }
  // A failed entitlement is also unknown, including the interval after retry clears the alert.
  let tries = 0, releaseRetry
  const retry = new Promise(resolve => { releaseRetry = resolve })
  const {page,ctx,issues} = await session(browser,{h5:true,override:async ({pathname}) => {
    if (pathname === '/workbench/summary') return ok({categories:[{kind:'IDENTITY',pending:5},{kind:'REFUND',pending:2}]})
    if (pathname !== '/admin/platform/features') return
    if (++tries === 1) return {status:200,body:{code:503,msg:'夹具暂不可用'}}
    await retry
    return ok([{id:'identity_verification',enabled:false}])
  }})
  try {
    await page.goto(origin+'/h5/refund')
    const button = page.locator('.h5-bottom-nav button[aria-label^="待办"]')
    await page.getByRole('button',{name:'待办，计数暂不可用'}).waitFor()
    const request = page.waitForRequest(r=>new URL(r.url()).pathname === '/api/admin/platform/features')
    await page.getByRole('alert').filter({hasText:'功能菜单加载失败'}).getByRole('button',{name:'重试'}).click()
    await request
    await page.getByRole('button',{name:'待办，计数同步中'}).waitFor()
    assert.equal(await button.locator('.nav-unread').count(),0)
    releaseRetry()
    await page.getByRole('button',{name:'待办，2项提醒'}).waitFor()
    assert.equal(await button.locator('.nav-unread').innerText(),'2')
    assert.deepEqual([...issues],[])
    console.log('PASS unknown on error/retry; denied feature excluded from the first numeric count')
  } finally { releaseRetry(); await ctx.close() }
} finally { await browser?.close(); await stop() }
