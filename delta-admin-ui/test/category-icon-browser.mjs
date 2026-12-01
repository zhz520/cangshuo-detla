// Run after the admin build; fixture reads and writes stay in this browser context.
import assert from 'node:assert/strict'
import path from 'node:path'
import {fileURLToPath,pathToFileURL} from 'node:url'
import {ok,origin,serveDist,session} from './admin-routes-browser-fixture.mjs'

const moduleId=process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const {chromium}=await import(path.isAbsolute(moduleId)?pathToFileURL(moduleId).href:moduleId)
const dist=process.env.CATEGORY_ICON_DIST
const stop=await serveDist(dist ? path.resolve(dist) : fileURLToPath(new URL('../dist',import.meta.url)))

async function roundedImage(frame,size){
  const img=frame.locator('img')
  await img.waitFor({state:'visible'})
  assert.deepEqual(await img.evaluate(img=>{
    const {width,height,borderRadius,objectFit}=getComputedStyle(img)
    const frame=getComputedStyle(img.parentElement)
    return [width,height,borderRadius,objectFit,frame.width,frame.height,frame.borderRadius,frame.overflow]
  }),[size+'px',size+'px','20%','contain',size+'px',size+'px','20%','hidden'])
}

let browser
try {
  browser=await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined})
  for(const theme of ['default','dark','neumorphism']){
    let row={id:1,name:'停用分类',status:0,icon:'/static/category-icons/headset.svg',iconSize:56}
    let reads=0
    const {page,ctx,issues}=await session(browser,{theme,override:({method,pathname,req})=>{
      if(pathname==='/product/category/all' && method==='GET'){reads++;return ok([row])}
      if(pathname==='/product/category' && method==='PUT'){row=req.postDataJSON();return ok(null)}
    }})
    try {
      await page.goto(origin+'/product/category')
      await page.waitForFunction(id=>(document.documentElement.dataset.theme||'default')===id,theme)
      const thumb=page.getByRole('row',{name:/停用分类/}).locator('.el-image')
      await roundedImage(thumb,50)
      await thumb.locator('img').click()
      const viewer=page.locator('.el-image-viewer__wrapper')
      await viewer.locator('img').waitFor({state:'visible'})
      await viewer.locator('.el-image-viewer__close').click()
      await viewer.waitFor({state:'hidden'})
      const edit=page.getByRole('button',{name:'编辑',exact:true})
      const dialog=page.getByRole('dialog',{name:'编辑分类'})
      const spin=dialog.locator('.el-slider input')
      for(const size of [24,37,80]){
        await edit.click()
        await spin.fill(String(size))
        await spin.press('Tab')
        await roundedImage(dialog.locator('.icon-current .el-image'),size)
        const refreshed=page.waitForResponse(r=>r.url()===origin+'/api/product/category/all')
        await dialog.getByRole('button',{name:'确定'}).click()
        await refreshed
        assert.equal(row.iconSize,size)
        assert.equal(row.status,0)
        await page.reload()
        await edit.click()
        assert.equal(await spin.inputValue(),String(size))
        await roundedImage(dialog.locator('.icon-current .el-image'),size)
        await dialog.getByRole('button',{name:'取消'}).click()
        console.log('PASS admin rounded preview, save and reload:',theme,size+'px')
      }
      assert.ok(reads>=7)
      assert.deepEqual([...issues],[])
    } finally { await ctx.close() }
  }
} finally {
  await browser?.close()
  await stop()
}
