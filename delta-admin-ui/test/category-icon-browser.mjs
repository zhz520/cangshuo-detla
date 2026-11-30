// Run after the admin build; fixture reads and writes stay in this browser context.
import assert from 'node:assert/strict'
import path from 'node:path'
import {fileURLToPath,pathToFileURL} from 'node:url'
import {ok,origin,serveDist,session} from './admin-routes-browser-fixture.mjs'

const moduleId=process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const {chromium}=await import(path.isAbsolute(moduleId)?pathToFileURL(moduleId).href:moduleId)
const stop=await serveDist(fileURLToPath(new URL('../dist',import.meta.url)))
let browser
try {
  browser=await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined})
  let row={id:1,name:'停用分类',status:0,icon:'/static/category-icons/headset.svg',iconSize:56}
  let reads=0
  const {page,issues}=await session(browser,{override:({method,pathname,req})=>{
    if(pathname==='/product/category/all' && method==='GET'){reads++;return ok([row])}
    if(pathname==='/product/category' && method==='PUT'){row=req.postDataJSON();return ok(null)}
  }})
  await page.goto(origin+'/product/category')
  const edit=page.getByRole('button',{name:'编辑',exact:true})
  const dialog=page.getByRole('dialog',{name:'编辑分类'})
  const spin=dialog.locator('.el-slider input')
  for(const size of [24,37,80]){
    await edit.click()
    await spin.fill(String(size))
    await spin.press('Tab')
    const refreshed=page.waitForResponse(r=>r.url()===origin+'/api/product/category/all')
    await dialog.getByRole('button',{name:'确定'}).click()
    await refreshed
    assert.equal(row.iconSize,size)
    assert.equal(row.status,0)
    await page.reload()
    await edit.click()
    assert.equal(await spin.inputValue(),String(size))
    assert.deepEqual(await dialog.locator('.icon-current img').evaluate(img=>{
      const {width,height}=getComputedStyle(img);return [width,height]
    }),[size+'px',size+'px'])
    await dialog.getByRole('button',{name:'取消'}).click()
    console.log('PASS admin save, reload, preview:',size+'px')
  }
  assert.ok(reads>=7)
  assert.deepEqual([...issues],[])
} finally {
  await browser?.close()
  await stop()
}
