// Against a compiled admin SPA, with the same loopback-only routing fixtures as the admin matrix.
import assert from 'node:assert/strict'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { origin, serveDist, session, ok } from './admin-routes-browser-fixture.mjs'
const mod=process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const {chromium}=await import(path.isAbsolute(mod)?pathToFileURL(mod).href:mod)
const stop=await serveDist(path.resolve(process.argv[2] || 'dist'))
let browser
try {
  browser=await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE})
  for (const reduced of [false,true]) {
    const {page,ctx,issues}=await session(browser,{reduced,override:async({pathname,method})=>{
      if(method==='GET' && pathname==='/admin/media/maintenance/status')return ok(null)
      if(method==='GET' && pathname==='/admin/media')return ok({records:[{id:1,name:'图片',path:'/file/qa-modal.png',previewUrl:'/file/qa-modal.png',mime:'image/png'}],total:1,page:1})
      if(method==='GET' && pathname==='/admin/cs-routing/groups') return ok([{id:42,name:'本地组',enabled:1,members:[]}])
    }})
    try {
      await page.addInitScript(()=>{
        Object.defineProperty(navigator,'deviceMemory',{value:8})
        Object.defineProperty(navigator,'hardwareConcurrency',{value:8})
        window.modalMotions=[]
        document.addEventListener('animationstart',e=>{if(e.animationName.startsWith('center-'))window.modalMotions.push(e.animationName)},true)
      })
      await page.goto(origin+'/chat/routing')
      await page.getByRole('tab',{name:'客服组',exact:true}).click()
      const pane=page.getByRole('tabpanel',{name:'客服组'}),trigger=pane.getByRole('button',{name:'新建客服组'})
      await trigger.focus();await trigger.click()
      const modal=page.locator('.el-dialog:visible')
      await modal.waitFor()
      assert.equal(await modal.evaluate(el=>getComputedStyle(el.closest('.el-overlay')).backdropFilter),reduced?'none':'blur(4px)')
      const input=modal.locator('input').first()
      await input.fill('未提交')
      await modal.evaluate(el=>Promise.allSettled(el.getAnimations().map(a=>a.finished)))
      const h=await modal.locator('.el-dialog__header').boundingBox(),x=h.x+12,y=h.y+10
      await page.mouse.move(x,y);await page.mouse.down();await page.mouse.move(x+5,y+32,{steps:6})
      assert.equal(await modal.evaluate(el=>el.hasAttribute('data-center-dragging')),!reduced)
      await page.waitForTimeout(110);await page.mouse.up()
      assert.equal(await input.inputValue(),'未提交')
      await page.waitForFunction(()=>!document.querySelector('.el-dialog[data-center-dragging]'))
      await modal.evaluate(el=>Promise.allSettled(el.getAnimations().map(a=>a.finished)))
      const grip=await modal.locator('.el-dialog__header').boundingBox(),gx=grip.x+12,gy=grip.y+10
      await page.mouse.move(gx,gy);await page.mouse.down();await page.mouse.move(gx,gy+140,{steps:8})
      assert.equal(await modal.evaluate(el=>el.hasAttribute('data-center-dragging')),!reduced)
      await page.mouse.up()
      if(reduced){assert.ok(await modal.isVisible());await page.keyboard.press('Escape')}
      await modal.waitFor({state:'hidden'})
      await page.waitForFunction(()=>!document.activeElement.closest('[role=dialog]'))
      const del=pane.getByRole('button',{name:'删除',exact:true}).first()
      await del.focus();await del.click()
      const box=page.locator('.el-message-box:visible');await box.waitFor()
      assert.equal(await box.evaluate(el=>getComputedStyle(el.closest('.el-overlay')).backdropFilter),reduced?'none':'blur(4px)')
      await box.getByRole('button',{name:'取消'}).click();await box.waitFor({state:'hidden'})
      const events=await page.evaluate(()=>window.modalMotions)
      if(reduced) assert.deepEqual(events,[])
      else for(const name of ['center-present','center-dismiss']) assert.equal(events.filter(e=>e===name).length,2,name)
      await page.goto(origin+'/system/media')
      await page.getByRole('button',{name:'预览 图片',exact:true}).click()
      const preview=page.locator('.el-dialog[data-presentation=media]:visible')
      await preview.waitFor()
      assert.equal(await preview.evaluate(el=>getComputedStyle(el.closest('.el-overlay')).backdropFilter),'none')
      assert.ok(!(await preview.evaluate(el=>getComputedStyle(el).animationName)).includes('center-'))
      await page.keyboard.press('Escape');await preview.waitFor({state:'hidden'})
      await page.goto(origin+'/h5/profile')
      await page.getByRole('button',{name:/主题外观/}).click()
      const sheet=page.getByRole('dialog',{name:'主题外观'})
      await sheet.waitFor();assert.ok(!await sheet.locator('.el-dialog').count())
      assert.equal(await sheet.evaluate(el=>getComputedStyle(el.closest('.el-overlay')).backdropFilter),'none')
      await page.keyboard.press('Escape');await sheet.waitFor({state:'hidden'})
      assert.deepEqual([...issues],[])
      console.log('PASS',reduced?'reduced':'motion','dialog + message-box, cancel only, form state, focus, media and staff sheet')
    } finally {await ctx.close()}
  }
} finally {await browser?.close();await stop()}
