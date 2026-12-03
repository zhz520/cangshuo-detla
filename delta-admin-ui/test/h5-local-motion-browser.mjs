// Local, synthetic content. Sample effective animations on the controls and disclosure itself.
import assert from 'node:assert/strict'
import path from 'node:path'
import { fileURLToPath,pathToFileURL } from 'node:url'
import { origin,session,serveDist } from './admin-routes-browser-fixture.mjs'
const mod=process.env.QA_PLAYWRIGHT_MODULE||'playwright'
const {chromium}=await import(path.isAbsolute(mod)?pathToFileURL(mod).href:mod)
const stop=await serveDist(path.resolve(process.argv[2]||fileURLToPath(new URL('../dist',import.meta.url))))
let browser
try {
  browser=await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE||undefined})
  for(const reduced of [false,true]){
    const {ctx,page,issues}=await session(browser,{h5:true,reduced})
    try {
      await page.goto(origin+'/h5/order/list')
      const chip=page.locator('.biz-chips button').nth(1)
      const transition=await chip.evaluate(el=>getComputedStyle(el).transitionDuration.split(',').map(parseFloat))
      await chip.click()
      assert.equal(await chip.getAttribute('aria-pressed'),'true')
      if(!reduced)assert.ok(transition.some(t=>t>0),'chip color transition')
      await page.goto(origin+'/h5/product/list')
      const details=page.locator('details.biz-secondary').first(), summary=details.locator('summary')
      await summary.waitFor()
      const canAnimate=await details.evaluate(el=>CSS.supports('interpolate-size','allow-keywords')&&CSS.supports('selector(details::details-content)'))
      const open=async()=>{
        await summary.click()
        assert.ok(await details.evaluate(el=>el.open))
        await details.getByRole('definition').first().waitFor()
      }
      await open()
      const end=await details.evaluate(async el=>{
        await Promise.allSettled(el.getAnimations({subtree:true}).map(a=>a.finished))
        const css=getComputedStyle(el,'::details-content')
        return {opacity:css.opacity,duration:css.transitionDuration,extent:el.querySelector('dl').getBoundingClientRect().height}
      })
      assert.ok(end.extent>0)
      if(canAnimate)assert.equal(end.duration.split(',').some(v=>parseFloat(v)>0),!reduced)
      await summary.click()
      assert.equal(await details.evaluate(el=>el.open),false)
      await page.goto(origin+'/h5/system/notice')
      await page.locator('.h5-header h1').filter({hasText:'公告管理'}).waitFor()
      await page.waitForFunction(()=>document.querySelector('.notice-heading > span[data-staff-repeat-title]')?.getClientRects().length===0)
      assert.ok(await page.locator('.notice-heading .el-switch').isVisible(),'hide only the duplicate, not its controls')
      assert.deepEqual([...issues],[])
      console.log('PASS chips + disclosure '+(reduced?'reduced':'motion'),end)
    } finally { await ctx.close() }
  }
} finally { await browser?.close();await stop() }
