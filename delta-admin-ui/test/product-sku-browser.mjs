// Only serves the local compiled admin and synthetic API fixtures.
import assert from 'node:assert/strict'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { origin,serveDist,session } from './admin-routes-browser-fixture.mjs'

const fixture=process.env.QA_PLAYWRIGHT_MODULE||'playwright'
const {chromium}=await import(path.isAbsolute(fixture)?pathToFileURL(fixture).href:fixture)
const closeServer=await serveDist(path.resolve(process.argv[2]||'dist'))
const browser=await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE||undefined})
try {
  const {ctx,page,issues}=await session(browser)
  try{
    let items=[],writes=0,stale=false
    let record={id:11,name:'测试商品',price:29,status:1,categoryId:9,serviceContent:'短说明',detail:'<p>长说明</p>'}, edits=0
    await page.route('**/api/product/11',r=>r.fulfill({json:{code:200,data:record}}))
    await page.route('**/api/product',r=>{
      assert.equal(r.request().method(),'PUT')
      const body=r.request().postDataJSON()
      assert.equal(body.id,11)
      record={...record,...body};edits++
      return r.fulfill({json:{code:200}})
    })
    await page.route('**/api/product/11/skus',r=>{
      if(r.request().method()==='GET')return r.fulfill({json:{code:200,data:items}})
      writes++
      if(stale)return r.fulfill({json:{code:409,msg:'规格或库存已变化，请重新加载后编辑'}})
      const data=r.request().postDataJSON()
      assert.equal(data.name,'三人两小时')
      assert.equal(data.price,55.50)
      assert.equal(data.stock,3)
      assert.equal(data.enabled,true)
      items=[{...data,id:46,revision:1}]
      return r.fulfill({json:{code:200}})
    })
    await page.goto(origin+'/product/edit/11')
    await page.getByRole('heading',{name:'商品规格'}).waitFor()
    await page.getByRole('button',{name:'新增规格'}).click()
    await page.getByLabel('规格名称',{exact:true}).fill('三人两小时')
    await page.locator('.sku-form .el-form-item').filter({hasText:'规格价格（元）'}).getByRole('spinbutton').fill('55.50')
    await page.locator('.sku-form .el-form-item').filter({hasText:'可售库存'}).getByRole('spinbutton').fill('3')
    await page.locator('.sku-form .el-switch__core').click()
    assert.equal(await page.getByRole('switch',{name:'在售'}).getAttribute('aria-checked'),'true')
    await page.getByRole('button',{name:'保存规格',exact:true}).click()
    try {await page.getByText('规格已保存',{exact:true}).waitFor()}
    catch(error){throw new Error('SKU editor: writes='+writes+'; '+await page.locator('.sku-editor').innerText(),{cause:error})}
    await page.getByText('可售 3',{exact:true}).waitFor()
    stale=true
    items=[{...items[0],stock:2,revision:2}]
    await page.getByRole('button',{name:'编辑规格 三人两小时'}).click()
    await page.getByRole('button',{name:'保存规格',exact:true}).click()
    await page.locator('.sku-editor [role="alert"]').getByText(/规格或库存已变化/).waitFor()
    await page.getByRole('button',{name:'重新加载规格'}).click()
    await page.getByText('可售 2',{exact:true}).waitFor()
    assert.equal(writes,2)
    for(const [label,value] of [['预计时长','45 分钟'],['服务方式','组队'],['注意事项','提前登录']]){
      await page.getByRole('textbox',{name:label,exact:true}).fill(value)
    }
    await page.getByRole('button',{name:'提交',exact:true}).click()
    await page.waitForURL('**/product/list')
    assert.equal(edits,1)
    assert.deepEqual([record.serviceContent,record.serviceDuration,record.serviceMethod,record.serviceNotice],['短说明','45 分钟','组队','提前登录'])
    assert.match(record.detail,/长说明/)
    await page.goto(origin+'/product/edit/11')
    await page.waitForFunction(()=>document.querySelector('input[placeholder="请输入商品名称"]')?.value==='测试商品')
    assert.equal(await page.getByRole('textbox',{name:'注意事项',exact:true}).inputValue(),'提前登录')
    await page.getByRole('textbox',{name:'注意事项',exact:true}).fill('')
    await page.getByRole('button',{name:'提交',exact:true}).click()
    await page.waitForURL('**/product/list')
    assert.equal(edits,2);assert.equal(record.serviceDuration,'45 分钟');assert.equal(record.serviceNotice,'')
    assert.deepEqual([...issues],[])
    console.log('Admin SKU browser: create, readback and stale stock, independent service fields and clear/readback OK')
  }finally{await ctx.close()}
}finally{await browser.close();await closeServer()}
