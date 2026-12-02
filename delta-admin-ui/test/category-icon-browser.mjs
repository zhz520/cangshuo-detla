// Run after the admin build; fixture reads and writes stay in this browser context.
import assert from 'node:assert/strict'
import path from 'node:path'
import {fileURLToPath,pathToFileURL} from 'node:url'
import {ok,origin,serveDist,session} from './admin-routes-browser-fixture.mjs'

const moduleId=process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const {chromium}=await import(path.isAbsolute(moduleId)?pathToFileURL(moduleId).href:moduleId)
const dist=process.env.CATEGORY_ICON_DIST
const stop=await serveDist(dist ? path.resolve(dist) : fileURLToPath(new URL('../dist',import.meta.url)))

async function roundedImage(frame,size,{uploaded=false,radius='22%'}={}){
  const img=frame.locator('img')
  await img.waitFor({state:'visible'})
  await img.evaluate(img=>img.decode())
  if(uploaded) assert.deepEqual(await img.evaluate(img=>[img.naturalWidth,img.naturalHeight]),[160,80])
  assert.deepEqual(await img.evaluate(img=>{
    const {width,height,borderRadius,objectFit}=getComputedStyle(img)
    const frame=getComputedStyle(img.parentElement)
    return [width,height,borderRadius,objectFit,frame.width,frame.height,frame.borderRadius,frame.overflow]
  }),[size+'px',size+'px',radius,uploaded?'cover':'contain',size+'px',size+'px',radius,'hidden'])
}

let browser
try {
  browser=await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined})
  for(const theme of ['default','dark','neumorphism']){
    let row={id:1,name:'停用分类',status:0,icon:'/static/category-icons/headset.svg',iconSize:56}
    const uploaded='/file/category-art-160x80.svg'
    let reads=0, rejectCreate=false, created=null
    const {page,ctx,issues}=await session(browser,{theme,override:({method,pathname,req})=>{
      if(pathname==='/product/category/all' && method==='GET'){reads++;return ok(created?[row,created]:[row])}
      if(pathname==='/product/category' && method==='POST'){
        if(rejectCreate) return {status:400,body:{code:400,msg:'合成分类未保存'}}
        created={...req.postDataJSON(),id:2}
        return ok(null)
      }
      if(pathname==='/product/category' && method==='PUT'){row=req.postDataJSON();return ok(null)}
    }})
    try {
      await page.route('**'+uploaded,route=>route.fulfill({contentType:'image/svg+xml',body:'<svg xmlns="http://www.w3.org/2000/svg" width="160" height="80"><rect width="160" height="80" fill="#2968db"/></svg>'}))
      await page.goto(origin+'/product/category')
      await page.waitForFunction(id=>(document.documentElement.dataset.theme||'default')===id,theme)
      const thumb=page.getByRole('row',{name:/停用分类/}).locator('.el-image')
      await roundedImage(thumb,50)
      await thumb.locator('img').click()
      const viewer=page.locator('.el-image-viewer__wrapper')
      await viewer.locator('img').waitFor({state:'visible'})
      await viewer.locator('.el-image-viewer__close').click()
      await viewer.waitFor({state:'hidden'})
      row={...row,icon:uploaded}
      await page.reload()
      await roundedImage(thumb,50,{uploaded:true})
      await thumb.locator('img').click()
      await viewer.locator('img').waitFor({state:'visible'})
      assert.deepEqual(await viewer.locator('img').evaluate(async img=>{
        await img.decode()
        return [img.naturalWidth,img.naturalHeight,img.clientWidth/img.clientHeight]
      }),[160,80,2],'full-size preview must keep the original aspect ratio')
      await viewer.locator('.el-image-viewer__close').click()
      await viewer.waitFor({state:'hidden'})
      const edit=page.getByRole('button',{name:'编辑',exact:true})
      const dialog=page.getByRole('dialog',{name:'编辑分类'})
      const spin=dialog.locator('.el-slider input')
      for(const size of [24,37,80]){
        await edit.click()
        await spin.fill(String(size))
        await spin.press('Tab')
        await roundedImage(dialog.locator('.icon-current .el-image'),size,{uploaded:true})
        const refreshed=page.waitForResponse(r=>r.url()===origin+'/api/product/category/all')
        await dialog.getByRole('button',{name:'确定'}).click()
        await refreshed
        assert.equal(row.iconSize,size)
        assert.equal(row.status,0)
        await page.reload()
        await edit.click()
        assert.equal(await spin.inputValue(),String(size))
        await roundedImage(dialog.locator('.icon-current .el-image'),size,{uploaded:true})
        await dialog.getByRole('button',{name:'取消'}).click()
        console.log('PASS admin rounded preview, save and reload:',theme,size+'px')
      }
      assert.ok(reads>=7)
      await edit.click()
      const toggle=dialog.getByRole('switch',{name:'图标圆角'})
      const input=dialog.getByRole('spinbutton',{name:'圆角大小（像素）'})
      // A stored explicit zero is distinct from both disabled and legacy percentage mode.
      for(const [preset,radius,enabled] of [
        ['小圆角 8px',8,1], ['适中 14px',14,1], ['圆形',50,1], ['disable',50,0],
        ['enable',50,1], ['input',0,1], ['默认 22%',null,1]
      ]) {
        if(preset==='disable'||preset==='enable') await toggle.locator('..').locator('.el-switch__core').click()
        else if(preset==='input'){await input.fill('0');await input.press('Tab')}
        else await dialog.getByRole('button',{name:preset,exact:true}).click()
        const css=enabled?(radius===null?'22%':radius+'px'):'0px'
        await roundedImage(dialog.locator('.icon-current .el-image'),80,{uploaded:true,radius:css})
        const reread=page.waitForResponse(r=>r.url()===origin+'/api/product/category/all')
        await dialog.getByRole('button',{name:'确定'}).click()
        await reread
        assert.equal(row.iconRadiusEnabled,Boolean(enabled))
        assert.equal(row.iconRadius,radius)
        await roundedImage(thumb,50,{uploaded:true,radius:css})
        await edit.click()
        assert.equal(await toggle.isChecked(),Boolean(enabled))
        if(enabled) assert.equal(await input.inputValue(),radius===null?'':String(radius))
      }
      await dialog.getByRole('button',{name:'取消'}).click()
      console.log('PASS radius presets, integer zero, disable and default round trips:',theme)
      if(theme==='default'){
        await page.getByRole('button',{name:'新增分类',exact:true}).click()
        const add=page.getByRole('dialog',{name:'新增分类'})
        await add.getByRole('textbox',{name:'名称',exact:true}).fill('新分类')
        await add.getByRole('button',{name:'适中 14px'}).click()
        rejectCreate=true
        await add.getByRole('button',{name:'确定'}).click()
        await page.getByText('合成分类未保存',{exact:true}).waitFor()
        assert.equal(created,null)
        assert.equal(await add.getByRole('spinbutton',{name:'圆角大小（像素）'}).inputValue(),'14')
        rejectCreate=false
        await add.getByRole('button',{name:'确定'}).click()
        await page.getByRole('row',{name:/新分类/}).getByRole('button',{name:'编辑',exact:true}).click()
        assert.equal(await input.inputValue(),'14')
        assert.equal(created.iconRadiusEnabled,true)
        assert.equal(created.iconRadius,14)
        await dialog.getByRole('button',{name:'取消'}).click()
        console.log('PASS create after validation failure retains draft and rereads stored radius')
      }
      assert.deepEqual([...issues],[])
    } finally { await ctx.close() }
  }
} finally {
  await browser?.close()
  await stop()
}
