// Browser interaction against the current local build, with isolated HTTP fixtures.
import assert from 'node:assert/strict'
import {fileURLToPath,pathToFileURL} from 'node:url'
import path from 'node:path'
import {serveDist,session,origin,ok} from './admin-routes-browser-fixture.mjs'
const driver=process.env.QA_PLAYWRIGHT_MODULE||'playwright'
const {chromium}=await import(path.isAbsolute(driver)?pathToFileURL(driver).href:driver)
const close=await serveDist(process.env.OPS_TEAM_DIST||fileURLToPath(new URL('../dist',import.meta.url)))
let browser
try {
  browser=await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE||undefined})
  for(const [auth,h5] of [['admin',false],['cs',true]]){
    const order={id:131,orderNo:'QA-TEAM',productName:'测试',amount:100,status:'PAID',requiredPlayerCount:2,csId:900001}
    let members=[],writes=[]
    const {page,ctx}=await session(browser,{auth,h5,override({pathname,method,req}){
      const base='/'+auth+'/order', detail=base+'/131',team=detail+'/teammates'
      if(method==='GET'&&pathname===base+'/list')return ok({records:[order],total:1})
      if(method==='GET'&&pathname===detail)return ok(order)
      if(method==='GET'&&pathname===detail+'/progress')return ok([])
      if(method==='GET'&&pathname===team)return ok(members)
      if(method==='GET'&&pathname.endsWith('/candidates'))return ok({maxConcurrent:3,players:{records:[
        {id:pathname.endsWith('/primary/candidates')?7:8,nickname:'队员甲',activeOrders:2},{id:9,nickname:'队员乙',activeOrders:3}]}})
      if(method==='POST'&&pathname.startsWith(team)){
        const data=req.postDataJSON()
        writes.push([pathname.slice(team.length),data])
        if(pathname===team+'/primary'){order.playerId=data.playerId;order.playerName='新主打手';order.status='WAITING_TEAMMATE'}
        if(pathname===team+'/direct'){members=[{id:31,playerId:8,nickname:'协同打手',status:'ACCEPTED',splitType:'FIFTY_FIFTY'}];order.status='ACCEPTED'}
        if(pathname===team+'/31/remove'){members[0].status='REPLACED';order.status='WAITING_TEAMMATE'}
        return ok(null)
      }
    }})
    try {
      page.setDefaultTimeout(12000)
      await page.goto(origin+(h5?'/h5':'')+'/order/list')
      await page.getByRole('button',{name:'详情',exact:true}).first().click()
      const choose=async()=>{
        const dialog=page.getByRole('dialog').last()
        await dialog.locator('.el-select').first().click()
        assert.equal(await page.getByRole('option',{name:/队员乙/}).getAttribute('aria-disabled'),'true')
        await page.getByRole('option',{name:/队员甲/}).click()
      }
      await page.getByRole('button',{name:'指定主打手',exact:true}).click()
      await choose()
      await page.getByRole('button',{name:'确认指定主打手'}).click()
      await page.getByRole('button',{name:'邀请队友',exact:true}).click()
      await page.getByText('直接入队',{exact:true}).click()
      await choose()
      await page.getByRole('button',{name:'确认直接入队'}).click()
      await page.getByRole('button',{name:'立即移除'}).click()
      await page.getByRole('dialog').last().locator('textarea').fill('结束协作')
      await page.getByRole('button',{name:'确认移除'}).click()
      await page.getByText('协同历史（1）').waitFor()
      assert.deepEqual(writes.map(w=>w[0]),['/primary','/direct','/31/remove'])
      console.log('PASS',auth,h5?'/h5':'/','primary, direct add, remove and capacity')
    }finally{await ctx.close()}
  }
  {
    let value='3', writes=0
    const key='order.max_active_per_player'
    const {ctx,page}=await session(browser,{override({method,pathname,req}){
      if(method==='GET' && pathname==='/system/config/list')
        return ok([{id:10,configKey:key,configName:'打手同时接单上限',valueType:'number',configGroup:'订单配置',configValue:value}])
      if(method==='PUT' && pathname==='/system/config/batch'){
        const payload=req.postDataJSON()
        const items=Array.isArray(payload)?payload:payload.items
        assert.equal(items.length,1);assert.equal(items[0].configKey,key)
        value=String(items[0].configValue);writes++;return ok(null)
      }
    }})
    try {
      await page.goto(origin+'/system/config?tab=order')
      const input=page.getByRole('spinbutton')
      await input.waitFor();assert.equal(Number(await input.inputValue()),3)
      await input.fill('4');await input.press('Tab')
      await Promise.all([page.waitForResponse(r=>r.url().endsWith('/system/config/batch')),
        page.getByRole('button',{name:'保存更改',exact:true}).click()])
      await page.reload();await input.waitFor()
      assert.equal(Number(await input.inputValue()),4);assert.equal(writes,1)
      console.log('PASS admin capacity: persisted numeric setting is read back after reload')
    }finally{await ctx.close()}
  }
}finally{await browser?.close();await close()}
