// Exercise only the supplied local build. The shared fixture denies external requests.
import assert from 'node:assert/strict'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import {ok,origin,serveDist,session} from './admin-routes-browser-fixture.mjs'
const moduleId=process.env.QA_PLAYWRIGHT_MODULE||'playwright'
const {chromium}=await import(path.isAbsolute(moduleId)?pathToFileURL(moduleId).href:moduleId)
const stop=await serveDist(path.resolve(process.argv[2]||'dist'))
const initial={rewardEnabled:true,minAmount:1,maxAmount:99,validDays:30,userDailyLimit:10,playerDailyLimit:5,pairDailyLimit:3,feePercent:5,captchaSeconds:120,captchaAttempts:5,captchaRefreshSeconds:10}
let browser
try{
  browser=await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE||undefined})
  for(const width of [320,390]){
    let reads=0,rules={...initial},saves=0,reversals=0,status='PAID'
    const {page,ctx,issues}=await session(browser,{override:({pathname,method,req})=>{
      if(pathname==='/cs/permissions')return ok(['*'])
      if(pathname==='/admin/reward-grab/settings'){
        if(method==='GET'){reads++;return ok(rules)}
        assert.equal(method,'PUT');rules=req.postDataJSON();saves++;return ok(null)
      }
      if(pathname==='/admin/rewards/7/reverse'){
        assert.equal(method,'POST');assert.equal(req.postDataJSON().reason,'测试冲正');reversals++
        status='REVERSAL_PENDING';return ok({status})
      }
      if(pathname==='/admin/rewards')return ok({records:[{id:7,orderNo:'TEST-42',rewardNo:'TEST-R',amount:6,income:5.7,fee:0.3,remark:'感谢配合',status}],total:1})
    }})
    try{
      await page.setViewportSize({width,height:800})
      await page.goto(origin+'/rewards')
      await page.getByText('留言：感谢配合').waitFor()
      assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'list fits '+width)
      await page.getByRole('button',{name:'详情',exact:true}).click()
      await page.getByRole('dialog').getByText('打赏留言',{exact:true}).waitFor()
      await page.keyboard.press('Escape')
      await page.getByRole('button',{name:'冲正',exact:true}).click()
      await page.locator('.el-message-box textarea').fill('测试冲正')
      await page.getByRole('button',{name:'确认冲正'}).click()
      await page.getByRole('button',{name:'重试冲正'}).waitFor()
      assert.equal(reversals,1)
      await page.goto(origin+'/system/reward-grab')
      const maximum=page.getByRole('spinbutton',{name:'最高打赏金额（元）'})
      await maximum.fill('80');await maximum.press('Tab')
      await page.getByRole('button',{name:'保存设置'}).click()
      await page.getByText('设置已保存并回读').waitFor()
      assert.deepEqual(rules,{...initial,maxAmount:80});assert.equal(saves,1);assert.equal(reads,2)
      assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'settings fit '+width)
      assert.deepEqual([...issues],[])
      console.log(width+'px: list, receipt, reversal, full settings PUT + GET passed')
    }finally{await ctx.close()}
  }
  for(const demo of [false,true]){
    let privateReads=0
    const {page,ctx,issues}=await session(browser,{override:({pathname,method})=>{
      if(pathname==='/cs/permissions')return ok(demo?['finance.read','system.manage','demo.read']:['finance.read'])
      if(pathname==='/admin/demo/overview')return ok({masked:true,total:1})
      if(pathname==='/admin/rewards'){
        privateReads++;assert.equal(method,'GET')
        return ok({records:[{id:1,orderNo:'TEST',amount:8,status:'PAID',remark:'只读'}],total:1})
      }
    }})
    try{
      await page.setViewportSize({width:390,height:800});await page.goto(origin+'/rewards')
      await page.getByText(demo?'演示账号仅可查看':'留言：只读',{exact:true}).waitFor()
      assert.equal(await page.getByRole('button',{name:'冲正',exact:true}).count(),0)
      if(demo){
        await page.goto(origin+'/system/reward-grab');await page.getByText('演示账号仅可查看').waitFor()
        assert.equal(await page.getByRole('button',{name:'保存设置'}).count(),0);assert.equal(privateReads,0)
      }
      assert.deepEqual([...issues],[])
      console.log(demo?'demo: private rewards and settings unavailable':'finance.read: no reversal')
    }finally{await ctx.close()}
  }
}finally{await browser?.close();await stop()}
