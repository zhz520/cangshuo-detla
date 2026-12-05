// Only a loopback fixture. Prove the missing-ID insert, normalized readback and failed-GET retry.
import assert from 'node:assert/strict'
import path from 'node:path'
import { chromium } from '../../delta-h5/node_modules/playwright/index.mjs'
import { origin, serveDist, session, ok } from './admin-routes-browser-fixture.mjs'
const stop = await serveDist(path.resolve(process.argv[2] || 'dist'))
let browser
try {
  browser = await chromium.launch({ executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  for (const h5 of [false,true]) {
    const name = {id:14,configKey:'site_name',configValue:'旧站点',configName:'平台名称',configGroup:'站点配置',valueType:'text'}
    const title = {id:null,configKey:'site_admin_title',configValue:'',configName:'管理后台标题',configGroup:'站点配置',valueType:'text'}
    let writes=0, failNext=false
    const {page,ctx,issues}=await session(browser,{h5,override:({pathname,method,req})=>{
      if(pathname==='/system/config/list'){
        if(failNext){ failNext=false;return {status:503,body:{code:503,msg:'隔离回读失败'}} }
        return ok([name,title])
      }
      if(pathname==='/system/config/batch' && method==='PUT'){
        assert.deepEqual(req.postDataJSON(),[{id:null,configKey:'site_admin_title',configValue:'隔离标题'}])
        writes++; title.id=15;title.configValue='隔离标题';failNext=true;return ok(null)
      }
    }})
    try {
      await page.goto(origin+(h5?'/h5':'')+'/system/config')
      const input=page.getByRole('textbox',{name:'管理后台标题',exact:true})
      await input.fill('隔离标题')
      await page.getByRole('button',{name:'保存更改',exact:true}).click()
      await page.getByRole('button',{name:'重新读取'}).click()
      await page.getByText('站点与品牌已保存',{exact:true}).waitFor()
      await page.reload()
      await input.waitFor()
      assert.equal(await input.inputValue(),'隔离标题')
      assert.equal(await page.getByRole('textbox',{name:'平台名称',exact:true}).inputValue(),'旧站点')
      assert.equal(writes,1)
      assert.deepEqual([...issues],[])
      console.log('PASS '+(h5?'H5':'PC')+' brand read/save/retry/reload, unchanged sibling and one PUT')
    } finally { await ctx.close() }
  }
} finally { await browser?.close();await stop() }
