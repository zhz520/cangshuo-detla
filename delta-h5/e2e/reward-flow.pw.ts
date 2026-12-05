import {expect,type Page,type Route} from '@playwright/test'
import {fixtureApi,test} from './apiFixture'
const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
const row={id:7,orderId:42,orderNo:'ORD-42',rewardNo:'RWD-7',amount:6,fee:0.3,income:5.7,status:'PAID',remark:'配合默契'}
const options={eligible:true,minAmount:5,maxAmount:30,balance:12,feePercent:5}
const creds=async(page:Page)=>page.addInitScript(()=>{
  for(const role of ['user','player']){
    const key='delta-h5:session:'+location.host+':'+role
    if(!localStorage.getItem(key))localStorage.setItem(key,role+'-fixture')
  }
})
const fits=async(page:Page)=>expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true)
for(const width of [320,390]){
  test('评价成功后打赏、限额、充值入口和同键重试 '+width,async({page})=>{
    await page.setViewportSize({width,height:800});await creds(page)
    let reviewed=false,paid=false,denied=false
    const posts:Record<string,string>[]=[]
    await fixtureApi(page,r=>{
      const p=new URL(r.request().url()).pathname
      if(p.endsWith('/order/review')){expect(r.request().method()).toBe('POST');reviewed=true;return ok(r,null)}
      if(p.endsWith('/order/42'))return ok(r,{id:42,orderNo:'ORD-42',status:reviewed?'REVIEWED':'CONFIRMED',productName:'测试服务'})
      if(p.endsWith('/order/42/reward')){
        expect(r.request().headers().authorization).toBe('Bearer user-fixture')
        if(r.request().method()==='POST'){
          posts.push(r.request().postDataJSON())
          if(posts.length===1)return r.abort()
          paid=true;return ok(r,row)
        }
        return ok(r,{...options,eligible:!paid&&!denied,reason:denied?'今日打赏次数已达上限':null,reward:paid?row:null})
      }
      return ok(r,[])
    })
    await page.goto('/reviews/new?orderId=42')
    await page.getByLabel('评价内容').fill('好配合');await page.getByRole('button',{name:'提交评价'}).click()
    await expect(page).toHaveURL('/orders/42');await expect(page.getByText('评价成功，感谢你的反馈。')).toBeVisible()
    await page.getByRole('button',{name:'打赏打手'}).click()
    await page.getByRole('button',{name:'喝杯奶茶 ¥18'}).click()
    await expect(page.getByRole('link',{name:'余额不足，去充值'})).toHaveAttribute('href','/wallet/recharge')
    const confirm=page.getByRole('button',{name:'确认余额打赏'})
    await expect(confirm).toBeDisabled()
    await page.getByRole('link',{name:'余额不足，去充值'}).click()
    await expect(page).toHaveURL('/wallet/recharge');await expect(page.getByText('暂无可用充值套餐')).toBeVisible()
    expect(posts).toHaveLength(0)
    await page.goBack();await page.getByRole('button',{name:'打赏打手'}).click()
    await page.getByLabel('打赏金额（元）').fill('31');await expect(confirm).toBeDisabled()
    await page.getByRole('button',{name:'鲜花 ¥6'}).click();await page.getByRole('button',{name:'配合默契'}).click()
    await fits(page);await confirm.click()
    const retry=page.getByRole('button',{name:'按原请求重试 ¥6.00'})
    await expect(retry).toBeEnabled();expect(posts).toHaveLength(1);await retry.click()
    await expect.poll(()=>posts.length).toBe(2);expect(posts[1]).toEqual(posts[0]);expect(posts[0]).toMatchObject({amount:'6.00',remark:'配合默契'})
    await expect(page.getByText('留言：配合默契')).toBeVisible();await expect(page.getByText('打赏单号：RWD-7')).toBeVisible()
    await expect(confirm).toHaveCount(0);await fits(page)
    paid=false;denied=true;await page.reload();await expect(page.getByText('今日打赏次数已达上限')).toBeVisible()
    await expect(page.getByRole('button',{name:'打赏打手'})).toHaveCount(0)
  })
  test('同一订单跨标签换账号清除草稿与旧余额 '+width,async({page})=>{
    await page.setViewportSize({width,height:800});await creds(page)
    let writes=0
    await fixtureApi(page,r=>{
      const p=new URL(r.request().url()).pathname
      if(r.request().method()!=='GET'){writes++;return ok(r,null)}
      if(p.endsWith('/order/42'))return ok(r,{id:42,status:'CONFIRMED',productName:'合成订单'})
      if(p.endsWith('/order/42/reward')){
        if(r.request().headers().authorization==='Bearer user-second')return r.fulfill({status:404,json:{code:404,msg:'订单不存在'}})
        return ok(r,options)
      }
      return ok(r,[])
    })
    await page.goto('/orders/42');await page.getByRole('button',{name:'打赏打手'}).click()
    await page.getByLabel('留言（选填）').fill('旧账户私有草稿')
    const other=await page.context().newPage()
    await other.route('**/fixture-account',r=>r.fulfill({contentType:'text/html',body:'<!doctype html><title>fixture</title>'}))
    await other.goto(new URL('/fixture-account',page.url()).href)
    await other.evaluate(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','user-second'))
    await expect(page.getByRole('button',{name:'刷新打赏账单'})).toBeVisible()
    await expect(page.getByLabel('留言（选填）')).toHaveCount(0);await expect(page.getByText(/可用余额/)).toHaveCount(0)
    expect(writes).toBe(0);await other.close()
  })
  test('老板支出、本人打手实收和订单回执互相隔离 '+width,async({page})=>{
    await page.setViewportSize({width,height:800});await creds(page)
    const seen:string[]=[]
    await fixtureApi(page,r=>{
      const p=new URL(r.request().url()).pathname, auth=r.request().headers().authorization
      expect(r.request().method()).toBe('GET')
      if(p.endsWith('/user/wallet'))return ok(r,{balance:12})
      if(p.endsWith('/user/rewards')||p.endsWith('/player/rewards')){
        const user=p.endsWith('/user/rewards');seen.push(p)
        if(user)expect(['Bearer user-fixture','Bearer user-second']).toContain(auth)
        else expect(auth).toBe('Bearer player-fixture')
        return ok(r,{records:auth==='Bearer user-second'?[]:[row],total:auth==='Bearer user-second'?0:1,current:1,size:10})
      }
      if(p.endsWith('/player/profile'))return ok(r,{id:3,status:'ACTIVE'})
      if(p.endsWith('/player/work/43'))return ok(r,{id:43,productName:'协作服务测试',playerId:99,status:'CONFIRMED',teammates:[{playerId:3,status:'ACCEPTED'}]})
      if(p.endsWith('/player/orders/43/reward'))throw new Error('协作打手不应请求主打手的回执')
      if(p.endsWith('/player/work/42'))return ok(r,{id:42,orderNo:'ORD-42',playerId:3,status:'CONFIRMED',amount:90,teammates:[]})
      if(p.endsWith('/player/orders/42/reward')){expect(auth).toBe('Bearer player-fixture');return ok(r,row)}
      if(p.endsWith('/earnings/summary'))return ok(r,{totalIncome:5.7,rewardIncome:5.7,balance:5.7})
      if(p.endsWith('/pay/transactions')||p.endsWith('/earnings/detail'))return ok(r,{records:[],pages:1})
      return ok(r,[])
    })
    await page.goto('/wallet');await page.getByRole('button',{name:'我的打赏支出'}).click()
    await expect(page.getByText('打赏单号：RWD-7')).toBeVisible();await expect(page.getByText(/打手实收/)).toHaveCount(0);await fits(page)
    const other=await page.context().newPage()
    await other.route('**/fixture-switch-account',r=>r.fulfill({contentType:'text/html',body:'<!doctype html><title>fixture</title>'}))
    await other.goto(new URL('/fixture-switch-account',page.url()).href)
    await other.evaluate(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','user-second'))
    await expect(page.getByText('打赏单号：RWD-7')).toHaveCount(0)
    await other.close()
    await page.getByRole('button',{name:'我的打赏支出'}).click()
    await expect(page.getByText('暂无打赏记录')).toBeVisible();await expect(page.getByText('留言：配合默契')).toHaveCount(0)
    await page.goto('/work/player/earnings');await page.getByRole('button',{name:'收到的打赏'}).click()
    await expect(page.getByText('打手实收 ¥5.7 · 服务费 ¥0.3')).toBeVisible();await fits(page)
    await page.goto('/work/player/orders/42');await expect(page.getByText('留言：配合默契')).toBeVisible()
    await expect(page.getByText('订单号：ORD-42',{exact:true}).last()).toBeVisible();await fits(page)
    await page.goto('/work/player/orders/43')
    await expect(page.getByText('协作服务测试',{exact:true}).last()).toBeVisible()
    await expect(page.getByText('留言：配合默契')).toHaveCount(0)
    expect(seen).toEqual(['/api/user/rewards','/api/user/rewards','/api/player/rewards'])
  })
}
