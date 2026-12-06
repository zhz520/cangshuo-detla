import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect,type Route } from '@playwright/test'
import { fixtureApi,test } from './apiFixture'
const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
const path=(r:Route)=>new URL(r.request().url()).pathname
test('guest checkout uses separated short-lived credentials and never reads or charges the user wallet',async({page})=>{
  let guestOrder=0,wx=0
  await fixtureApi(page,r=>{
    const p=path(r),token=r.request().headers().authorization
    if(p.endsWith('/system/config/site'))return ok(r,{order_purchase_enabled:'true',order_guest_checkout_enabled:'true',wx_pay_enabled:'true',wx_pay_official_enabled:'true'})
    if(p.endsWith('/product/12'))return ok(r,{})
    if(p.endsWith('/quote')){expect(token).toBeUndefined();return ok(r,{productId:12,productName:'游客测试商品',amount:25})}
    if(p.endsWith('/guest/orders')){
      expect(token).toBeUndefined();expect(r.request().postDataJSON()).toMatchObject({privacyAccepted:true,order:{productId:'12',amount:'25.00'}})
      guestOrder++;return ok(r,{token:'guest-fixture',orderId:37})
    }
    if(p.endsWith('/order/37')){
      expect(token).toBe('Bearer guest-fixture');return ok(r,{id:37,status:'PENDING_PAYMENT',amount:'25.00'})
    }
    if(p.endsWith('/wx/official/37')){
      expect(token).toBe('Bearer guest-fixture');wx++
      return ok(r,{authorizeUrl:'https://open.weixin.qq.com/connect/oauth2/authorize?a=b#wechat_redirect'})
    }
    throw new Error('Unexpected guest endpoint '+p)
  })
  await page.goto('/checkout/12')
  await page.getByLabel('下单手机号').fill('19900000000')
  await page.getByLabel(/查单码/).fill('Demo1234')
  await page.getByRole('checkbox').check()
  await page.getByRole('button',{name:'提交订单'}).click()
  await expect(page).toHaveURL(/\/orders\/37\/pay$/)
  await expect(page.getByRole('button',{name:/余额支付/})).toHaveCount(0)
  await page.getByRole('button',{name:'微信支付',exact:true}).click()
  await expect(page.getByRole('img',{name:'微信订单支付二维码'})).toBeVisible()
  const storage=await page.evaluate(()=>({
    guest:sessionStorage.getItem('delta-h5:session:'+location.host+':guest'),
    user:localStorage.getItem('delta-h5:session:'+location.host+':user'),
    persists:JSON.stringify([sessionStorage,localStorage]),
  }))
  expect(storage.guest).toBe('guest-fixture');expect(storage.user).toBeNull()
  expect(storage.persists).not.toContain('Demo1234')
  expect([guestOrder,wx]).toEqual([1,1])
})
test('a confirmed order can be evaluated with the customer identity, not the player token',async({page})=>{
  let reviewed=false,writes=0
  await page.addInitScript(()=>{
    localStorage.setItem('delta-h5:session:'+location.host+':user','customer-fixture')
    localStorage.setItem('delta-h5:session:'+location.host+':player','player-fixture')
  })
  await fixtureApi(page,r=>{
    expect(r.request().headers().authorization).toBe('Bearer customer-fixture')
    const p=path(r)
    if(p.endsWith('/order/11'))return ok(r,{id:11,status:reviewed?'REVIEWED':'CONFIRMED',productName:'测试完成单'})
    if(p.endsWith('/progress')||p.endsWith('/refunds'))return ok(r,[])
    if(p.endsWith('/review')){
      expect(r.request().postDataJSON()).toEqual({orderId:'11',rating:4,content:'测试评价',images:'',anonymous:false})
      reviewed=true;writes++;return ok(r,null)
    }
    return r.fulfill({status:404,json:{code:404}})
  })
  await page.goto('/#/pages/review/create?orderId=11')
  await page.getByLabel('评分').selectOption('4')
  await page.getByLabel('评价内容').fill('测试评价')
  await page.getByRole('button',{name:'提交评价'}).click()
  await expect(page).toHaveURL(/\/orders\/11$/)
  await expect(page.getByRole('link',{name:'评价服务'})).toHaveCount(0)
  expect(writes).toBe(1)
})
test('maintenance retry returns home only when service flags are both clear',async({page})=>{
  let suspended=true
  await fixtureApi(page,r=>{
    if(path(r).endsWith('/maintenance/status'))return ok(r,{suspended,updating:false})
    if(path(r)==='/api/public/bootstrap')return ok(r,homeBootstrap())
    return ok(r,[])
  })
  await page.goto('/#/pages/maintenance/index')
  await page.getByRole('button',{name:'检查是否恢复'}).click()
  await expect(page.getByRole('main').getByRole('status')).toHaveText('服务暂未恢复')
  suspended=false
  await page.getByRole('button',{name:'检查是否恢复'}).click()
  await expect(page.getByRole('heading',{name:'推荐服务'})).toBeVisible()
})

test('privacy request requires explicit confirmation and does not delete accounts directly',async({page})=>{
  let submitted=false,writes=0
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','customer-fixture'))
  await fixtureApi(page,r=>{
    const p=path(r)
    expect(r.request().headers().authorization).toBe('Bearer customer-fixture')
    if(p==='/api/user/privacy/closure-check') return ok(r,{eligible:true,blockers:[],hasIdentity:true,hasPendingRequest:submitted})
    expect(p).toBe('/api/user/privacy/requests')
    if(r.request().method()==='POST'){
      expect(r.request().postDataJSON()).toEqual({kind:'CLOSE_ACCOUNT',note:''})
      submitted=true;writes++;return ok(r,null)
    }
    return ok(r,submitted?[{id:1,kind:'CLOSE_ACCOUNT',status:'PENDING'}]:[])
  })
  await page.goto('/#/pages/mine/privacy-center')
  await page.getByRole('button',{name:'申请注销账号'}).click()
  expect(writes).toBe(0)
  await page.getByRole('button',{name:'确认提交申请'}).click()
  await expect(page.getByRole('heading',{name:'注销账号 · 待处理'})).toBeVisible()
  await expect(page.getByRole('button',{name:'申请注销账号'})).toBeDisabled()
  expect(writes).toBe(1)
})
test('player chat route ignores caller-supplied role and reads only as a player',async({page})=>{
  await page.addInitScript(()=>{
    localStorage.setItem('delta-h5:session:'+location.host+':user','customer-fixture')
    localStorage.setItem('delta-h5:session:'+location.host+':player','player-fixture')
  })
  await fixtureApi(page,r=>{
    const url=new URL(r.request().url())
    if(url.pathname==='/api/workbench/summary'){
      expect(r.request().headers().authorization).toBe('Bearer player-fixture')
      return ok(r,{systemUnread:0,chatUnread:0})
    }
    expect(url.searchParams.get('chatRole')).toBe('PLAYER')
    expect(r.request().headers().authorization).toBe('Bearer player-fixture')
    if(url.pathname.endsWith('/session/77'))return ok(r,{id:77,targetName:'测试对方'})
    return ok(r,{records:[{id:1,type:'TEXT',content:'打手消息测试',senderType:'PLAYER'}],pages:1})
  })
  await page.goto('/#/pages-player/chat/room?sessionId=77&chatRole=USER')
  await expect(page).toHaveURL(/\/work\/player\/messages\/77$/)
  await expect(page.getByText('打手消息测试')).toBeVisible()
  await expect(page.getByRole('link',{name:'返回消息'})).toHaveAttribute('href','/work/player/messages')
})
