import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect,type Locator,type Page,type Route } from '@playwright/test'
import { fixtureApi,test } from './apiFixture'
import { captcha } from './fixtures/captcha'

// Local UI-contract fixtures only. No customer session, live order or outbound write.
const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
const pathOf=(r:Route)=>new URL(r.request().url()).pathname
function gate(){
  let release!:()=>void
  const wait=new Promise<void>(resolve=>{release=resolve})
  return {wait,release}
}
async function player(page:Page){
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':player','local-overlay-player'))
  await page.routeWebSocket('**/ws/chat',()=>{})
}
async function scrollBody(dialog:Locator){
  const body=dialog.locator('.ui-overlay-body'),head=dialog.locator('.ui-overlay-head'),foot=dialog.locator('.ui-overlay-foot')
  await expect.poll(()=>body.evaluate(el=>el.scrollHeight-el.clientHeight)).toBeGreaterThan(0)
  const top=(await head.boundingBox())!,bottom=(await foot.boundingBox())!
  const viewport=dialog.page().viewportSize()!
  expect(top.y).toBeGreaterThanOrEqual(-1)
  expect(bottom.y+bottom.height).toBeLessThanOrEqual(viewport.height+1)
  await body.evaluate(el=>{el.scrollTop=el.scrollHeight})
  expect(await body.evaluate(el=>el.scrollTop)).toBeGreaterThan(0)
  expect((await head.boundingBox())!.y).toBeCloseTo(top.y,0)
  expect((await foot.boundingBox())!.y).toBeCloseTo(bottom.y,0)
}

test.use({viewport:{width:320,height:380},reducedMotion:'reduce'})

test('排序 Sheet：仅正文滚动，Esc 归焦，连开后仍按原 orderBy 读取',async({page})=>{
  const sorts:(string|null)[]=[]
  await fixtureApi(page,r=>{
    expect(r.request().method()).toBe('GET')
    if(pathOf(r)==='/api/public/bootstrap')return ok(r,homeBootstrap())
    if(pathOf(r)==='/api/product/recommend')sorts.push(new URL(r.request().url()).searchParams.get('orderBy'))
    return ok(r,[])
  })
  await page.setViewportSize({width:320,height:286})
  await page.goto('/')
  const trigger=page.getByRole('button',{name:'更多',exact:true}),dlg=page.getByRole('dialog',{name:'商品排序'})
  await trigger.click()
  await expect(dlg).toHaveAttribute('data-presentation','sheet')
  await expect(dlg.getByRole('button',{name:'关闭'})).toBeFocused()
  await scrollBody(dlg)
  await page.keyboard.press('Escape');await expect(trigger).toBeFocused()
  await trigger.press('Enter')
  await dlg.getByRole('button',{name:'价格由高到低'}).click()
  await expect.poll(()=>sorts).toEqual(['price_desc'])
  await expect(trigger).toBeFocused()
  await trigger.click();await expect(dlg.getByRole('button',{name:'价格由高到低'})).toHaveAttribute('aria-pressed','true')
  await dlg.getByRole('link',{name:'查看全部商品'}).click()
  await expect(page).toHaveURL(/\/catalog$/);await expect(page.locator('dialog:modal')).toHaveCount(0)
})

test('购物车 Sheet：50 项边界、完整规格、指定打手与结算目标，连点不重复加购',async({page})=>{
  await page.addInitScript(()=>sessionStorage.setItem('delta-h5:cart:guest',JSON.stringify(
    Array.from({length:50},(_,i)=>({product:String(100+i),sku:'3',player:'7',title:'本地回归商品 '+i,spec:'双人规格'})))))
  await fixtureApi(page,r=>{
    expect(r.request().method()).toBe('GET')
    const p=pathOf(r)
    return ok(r,p==='/api/app/product/16'?{product:{id:16,name:'当前商品',price:10}}:
      p==='/api/system/config/site'?{order_purchase_enabled:'true'}:[])
  })
  await page.goto('/products/16')
  const trigger=page.getByRole('button',{name:'购物车',exact:true}),dlg=page.getByRole('dialog',{name:'购物车'})
  await trigger.click();await expect(dlg).toHaveAttribute('data-presentation','sheet')
  await expect(dlg.getByRole('button',{name:'关闭'})).toBeFocused()
  const add=dlg.getByRole('button',{name:'加入当前商品'})
  await expect(add).toBeDisabled();await scrollBody(dlg)
  const last=dlg.locator('.cart-line').last()
  await expect(last).toContainText('本地回归商品 49');await expect(last).toContainText('双人规格')
  await expect(last.getByRole('link',{name:'去结算'})).toHaveAttribute('href','/checkout/149?sku=3&player=7&cart=1')
  await last.getByRole('button',{name:'移除'}).click();await expect(add).toBeEnabled()
  await add.evaluate(el=>{(el as HTMLButtonElement).click();(el as HTMLButtonElement).click()})
  await expect(dlg.locator('.cart-line')).toHaveCount(50)
  await expect(dlg.getByRole('button',{name:'已加入购物车'})).toBeDisabled()
  await page.keyboard.press('Escape');await expect(trigger).toBeFocused()
})

for(const action of ['接受','拒绝'] as const)test('邀请 Center：快开另一对象，只'+action+'所选主订单；'+(action==='接受'?'离页隔离旧回包':'回读后归焦'),async({page})=>{
  await player(page)
  const sent=gate(),writes:string[]=[]
  const name='邀请人乙'+'长姓名'.repeat(6),orderNo='LOCAL-B-'+'1234567890'.repeat(5)
  let listReads=0,handled=false
  await page.setViewportSize({width:320,height:215})
  await fixtureApi(page,async r=>{
    const p=pathOf(r)
    if(r.request().method()==='POST'){
      writes.push(p);await sent.wait;handled=true;return ok(r,null)
    }
    if(p==='/api/player/order/invite-list'){
      listReads++
      return ok(r,[{id:1,orderId:71,orderNo:'LOCAL-A',fromNickname:'邀请人甲',status:'INVITED'},
        {id:2,orderId:82,orderNo,fromNickname:name,status:!handled?'INVITED':action==='接受'?'ACCEPTED':'REJECTED',splitType:'CUSTOM',splitAmount:26.8},
        {id:3,orderId:93,status:'ACCEPTED'}])
    }
    return ok(r,p==='/api/player/work/93'?{id:93,status:'PAID'}:{})
  })
  await page.goto('/work/player/invites')
  const buttons=page.getByRole('button',{name:action+'邀请',exact:true}),question=page.getByRole('dialog',{name:action+'邀请？'})
  await buttons.first().click();await expect(question).toHaveAttribute('data-presentation','center')
  await expect(question.getByRole('button',{name:'取消'})).toBeFocused()
  await page.keyboard.press('Escape');await expect(buttons.first()).toBeFocused()
  await buttons.first().click()
  // Reopen before the native close event of the first invocation is delivered.
  await buttons.nth(1).evaluate(b=>{
    document.querySelector<HTMLButtonElement>('dialog:modal [autofocus]')!.click()
    ;(b as HTMLButtonElement).click()
  })
  await expect(question).toContainText(name+' · 订单：'+orderNo)
  await expect(question).toContainText('队友分成：¥26.80')
  await expect(question.getByRole('button',{name:'取消'})).toBeFocused()
  await scrollBody(question)
  const endpoint='/api/player/order/82/'+(action==='接受'?'accept-invite':'reject-invite')
  try{
    await question.getByRole('button',{name:'确认'+action}).evaluate(b=>{(b as HTMLButtonElement).click();(b as HTMLButtonElement).click()})
    await expect.poll(()=>writes.slice()).toEqual([endpoint])
    await expect(buttons.nth(1)).toBeDisabled()
    if(action==='接受'){
      await page.getByRole('link',{name:'查看订单'}).click();await expect(page).toHaveURL(/\/orders\/93$/)
    }
    const finished=page.waitForEvent('requestfinished',r=>new URL(r.url()).pathname===endpoint)
    sent.release();await finished
    if(action==='接受')await page.goBack()
    else await expect(page.getByRole('button',{name:'收到的'})).toBeFocused()
    await expect(buttons).toHaveCount(1)
    await expect(page.locator('article').filter({hasText:orderNo}).getByText(action==='接受'?'在队':'已拒绝',{exact:true})).toBeVisible()
    expect(listReads).toBe(2);expect(writes).toEqual([endpoint])
  }finally{sent.release()}
})

test('接单 Center：旧挑战不解锁新表单；六位门禁；提交中 Esc 与重复确认均无效',async({page})=>{
  await player(page)
  const old=gate(),posted=gate(),devices:string[]=[],writes:unknown[]=[]
  await fixtureApi(page,async r=>{
    const p=pathOf(r)
    if(p==='/api/player/order/61/accept-challenge'){
      expect(r.request().method()).toBe('GET')
      devices.push(new URL(r.request().url()).searchParams.get('deviceId')!)
      if(devices.length===1){await old.wait;return ok(r,{required:false})}
      return ok(r,{required:true,captchaId:'fresh-proof',image:captcha})
    }
    if(r.request().method()==='POST'){
      expect(p).toBe('/api/player/order/61/accept')
      writes.push(r.request().postDataJSON());await posted.wait
      return r.fulfill({status:409,json:{code:409,msg:'请先核对本地测试订单'}})
    }
    return ok(r,p==='/api/player/order/hall'?{records:[{id:61,orderNo:'LOCAL-61',status:'PAID',amount:60}],pages:1}:[])
  })
  await page.goto('/work/player/hall')
  const trigger=page.getByRole('button',{name:'立即接单'}),dlg=page.getByRole('dialog',{name:'接单验证'})
  try{
    await trigger.click();await expect(dlg).toHaveAttribute('data-presentation','center')
    await expect(dlg.getByRole('button',{name:'取消'})).toBeFocused()
    await expect.poll(()=>devices.length).toBe(1)
    await trigger.evaluate(b=>{
      document.querySelector<HTMLButtonElement>('dialog:modal [autofocus]')!.click()
      ;(b as HTMLButtonElement).click()
    })
    const input=dlg.getByRole('textbox',{name:'接单验证码'}),submit=dlg.getByRole('button',{name:'确认接单'})
    await expect(input).toBeVisible();old.release()
    await input.fill('12345');await input.press('Enter');await expect(submit).toBeDisabled()
    await expect(dlg).toContainText('订单 ID：61');expect(writes).toEqual([])
    await input.fill('123456');await expect(submit).toBeEnabled()
    await dlg.locator('form').evaluate(el=>{const form=el as HTMLFormElement;form.requestSubmit();form.requestSubmit()})
    await expect.poll(()=>writes.length).toBe(1)
    await expect(submit).toBeDisabled();await expect(dlg.getByRole('button',{name:'取消'})).toBeDisabled()
    await page.keyboard.press('Escape');await page.mouse.click(1,1)
    await expect(dlg.getByRole('status')).toHaveText('正在接单…')
    posted.release()
    await expect(page.getByRole('alert')).toHaveText('请先核对本地测试订单')
    // The hall refresh unmounts the old row; focus must not fall back to <body>.
    await expect(page.getByRole('main')).toBeFocused()
    expect(devices).toHaveLength(2);expect(devices[1]).toMatch(/^device-[0-9a-f-]{36}$/)
    expect(writes).toEqual([{deviceId:devices[1],captchaId:'fresh-proof',captchaCode:'123456'}])
  }finally{old.release();posted.release()}
})

test('接单详情：异常挑战不可提交，免验证码也须确认；返回重进后不接收旧单回包',async({page})=>{
  await player(page)
  const post=gate(),order={id:61,orderNo:'LOCAL-61',productName:'本地回归服务',status:'PAID'}
  const writes:unknown[]=[]
  let proofs=0,details=0,device=''
  await fixtureApi(page,async r=>{
    const p=pathOf(r)
    if(r.request().method()==='POST'){
      expect(p).toBe('/api/player/order/61/accept')
      writes.push(r.request().postDataJSON());await post.wait
      return r.fulfill({status:409,json:{code:409,msg:'上一页面的接单结果'}})
    }
    if(p==='/api/player/order/61/accept-challenge'){
      device=new URL(r.request().url()).searchParams.get('deviceId')!
      return ok(r,++proofs===1?{required:true,captchaId:'incomplete'}:{required:false})
    }
    if(p==='/api/player/work/61'){details++;return ok(r,order)}
    return ok(r,p==='/api/player/order/hall'?{records:[order],pages:1}:p==='/api/player/profile'?{id:7}:[])
  })
  await page.goto('/work/player/hall')
  const link=page.getByRole('link',{name:'查看详情：本地回归服务'}),open=page.getByRole('button',{name:'接单',exact:true})
  const dlg=page.getByRole('dialog',{name:'接单验证'}),submit=dlg.getByRole('button',{name:'确认接单'})
  try{
    await link.click();await open.click()
    await expect(dlg.getByRole('alert')).toHaveText('接单验证码异常')
    await expect(submit).toBeDisabled();expect(writes).toEqual([])
    await dlg.getByRole('button',{name:'重试验证'}).click()
    await expect(submit).toBeEnabled();await expect(dlg.getByRole('textbox')).toHaveCount(0)
    expect(writes).toEqual([]);await submit.click()
    await expect.poll(()=>writes.slice()).toEqual([{deviceId:device}])
    await page.goBack();await expect(page).toHaveURL(/\/hall$/)
    await link.click();await open.click();await expect(submit).toBeEnabled()
    const finished=page.waitForEvent('requestfinished',r=>r.method()==='POST'&&new URL(r.url()).pathname==='/api/player/order/61/accept')
    post.release();await finished
    await expect(dlg).toBeVisible();await expect(submit).toBeEnabled()
    await page.keyboard.press('Escape');await expect(open).toBeFocused()
    await expect(page.getByText('上一页面的接单结果')).toHaveCount(0)
    expect([details,proofs,writes.length]).toEqual([2,3,1])
  }finally{post.release()}
})
