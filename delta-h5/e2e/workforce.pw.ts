import { expect,type Route } from '@playwright/test'
import { fixtureApi,test } from './apiFixture'
const ok=(route:Route,data:unknown)=>route.fulfill({json:{code:200,data}})
const path=(route:Route)=>new URL(route.request().url()).pathname

test('buyer tier is shown on player tasks, related orders and authorized order cards only',async({page})=>{
  await page.addInitScript(()=>{
    localStorage.setItem('delta-h5:session:'+location.host+':player','player-fixture')
    localStorage.setItem('delta-h5:session:'+location.host+':user','user-fixture')
  })
  const badge={name:'合成黄金会员',rank:3,iconKey:null,iconUrl:null,iconSize:null}
  const own={id:11,productName:'合成会员订单',orderNo:'TEST-11',status:'ACCEPTED',playerId:2,customerMembership:badge}
  await fixtureApi(page,route=>{
    const p=path(route)
    if(p==='/api/system/config/site')return ok(route,{})
    if(p.endsWith('/category/tree'))return ok(route,[])
    const user=route.request().headers().authorization==='Bearer user-fixture'
    if(p.endsWith('/workbench/summary')){
      const url=new URL(page.url())
      const role=url.pathname.startsWith('/work/player') || url.searchParams.get('role')==='player'?'player':'user'
      expect(route.request().headers().authorization).toBe('Bearer '+role+'-fixture')
      return ok(route,{categories:[],systemUnread:0,chatUnread:0})
    }
    if(p.endsWith('/workbench/tasks'))return ok(route,{tasks:[{id:'11',kind:user?'PAY':'START',version:'1',title:'合成待办',customerMembership:badge}],hasMore:false})
    expect(user).toBe(false)
    if(p.endsWith('/player/profile'))return ok(route,{id:2,status:'ACTIVE',isOnline:1})
    if(p.endsWith('/work/my'))return ok(route,{records:[own],pages:1})
    if(p.endsWith('/order/hall'))return ok(route,{records:[{...own,status:'PAID'}],pages:1})
    if(p.endsWith('/work/11'))return ok(route,own)
    if(p.endsWith('/progress'))return ok(route,[])
    if(p.endsWith('/session/by-order/11')||p.endsWith('/session/77'))return ok(route,{id:77,status:'ACTIVE',targetType:'USER',targetName:'合成买家',customerMembership:badge})
    if(p.endsWith('/message/list'))return ok(route,{pages:1,records:[
      {id:2,type:'ORDER',senderType:'USER',content:JSON.stringify({id:22,name:'无归属订单',customerMembership:{name:'伪造徽章'}})},
      {id:1,type:'ORDER',senderType:'USER',content:JSON.stringify({id:11,name:'合成订单卡'}),customerMembership:badge},
    ]})
    return route.fulfill({status:404,json:{code:404}})
  })
  const label=page.getByText(badge.name,{exact:true})
  await page.goto('/work/tasks?role=player')
  await expect(page.getByRole('article').filter({hasText:'合成待办'}).getByText(badge.name,{exact:true})).toBeVisible()
  await page.getByRole('link',{name:'查看客户待办'}).click()
  await expect(page.getByText('合成待办',{exact:true})).toBeVisible()
  await expect(label).toHaveCount(0)
  await page.goto('/work/player/hall')
  await expect(page.getByRole('article').filter({hasText:'合成会员订单'}).getByText(badge.name,{exact:true})).toBeVisible()
  await page.goto('/work/player/orders')
  await expect(label).toBeVisible()
  await page.getByRole('link',{name:/合成会员订单/}).click()
  await expect(label).toBeVisible()
  await page.getByRole('link',{name:'联系下单用户'}).click()
  await expect(page.locator('.chat-head').getByText(badge.name,{exact:true})).toBeVisible()
  await expect(page.getByRole('link',{name:/合成订单卡/}).getByText(badge.name,{exact:true})).toBeVisible()
  await expect(page.getByRole('link',{name:/无归属订单/}).getByText(badge.name,{exact:true})).toHaveCount(0)
  await expect(page.getByText('伪造徽章')).toHaveCount(0)
})

test('staff entry points at the configured staff H5 without storing or forwarding staff credentials',async({page})=>{
  let valid=true
  await page.addInitScript(()=>{
    localStorage.setItem('delta-h5:session:'+location.host+':user','customer-fixture')
    localStorage.setItem('delta-h5:session:'+location.host+':cs','expired-staff-fixture')
  })
  await fixtureApi(page,route=>{
    expect(path(route)).toBe('/api/system/config/site')
    expect(route.request().headers().authorization).toBeUndefined()
    return ok(route,{staff_web_url:valid?'https://staff.example.test':new URL(route.request().url()).origin})
  })
  await page.goto('/#/pages-cs/login/index')
  await expect(page.getByRole('link',{name:'进入工作人员后台'})).toHaveAttribute('href','https://staff.example.test/h5/login?from=customer-h5')
  expect(await page.evaluate(()=>localStorage.getItem('delta-h5:session:'+location.host+':cs'))).toBeNull()
  expect(await page.evaluate(()=>localStorage.getItem('delta-h5:session:'+location.host+':user'))).toBe('customer-fixture')
  valid=false;await page.reload()
  await expect(page.getByText(/未配置有效的工作人员后台地址/)).toBeVisible()
  await expect(page.getByRole('link',{name:'进入工作人员后台'})).toHaveCount(0)
})

test('player signs in with its own token, passes grab verification and reads history only after acceptance',async({page})=>{
  let accepted=false,device='',historyReads=0,writes=0
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','customer-fixture'))
  await fixtureApi(page,route=>{
    const p=path(route),auth=route.request().headers().authorization
    if(p.endsWith('/switch-to-player')){
      expect(auth).toBe('Bearer customer-fixture')
      return ok(route,{token:'player-fixture'})
    }
    if(p.endsWith('/category/tree'))return ok(route,[])
    expect(auth).toBe('Bearer player-fixture')
    if(p.endsWith('/player/profile'))return ok(route,{id:2,nickname:'测试打手',status:'ACTIVE',isOnline:1})
    if(p.endsWith('/hall'))return ok(route,{records:[{id:11,productName:'测试接单',status:'PAID'}],pages:1})
    if(p.endsWith('/work/11'))return ok(route,{id:11,productName:'测试接单',status:accepted?'ACCEPTED':'PAID',playerId:accepted?2:null,contact:accepted?'测试联系方式':undefined})
    if(p.endsWith('/accept-challenge')){
      device=new URL(route.request().url()).searchParams.get('deviceId')!
      return ok(route,{required:true,captchaId:'test-challenge',image:'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII='})
    }
    if(p.endsWith('/accept')){
      expect(route.request().postDataJSON()).toEqual({deviceId:device,captchaId:'test-challenge',captchaCode:'123456'})
      accepted=true;writes++;return ok(route,null)
    }
    if(p.endsWith('/progress')){
      expect(accepted).toBe(true);historyReads++
      return ok(route,[{id:1,content:'已接单',type:'ACCEPT'}])
    }
    return route.fulfill({status:404,json:{code:404}})
  })
  await page.goto('/work/player')
  await page.getByRole('button',{name:'进入打手工作台'}).click()
  await page.getByRole('link',{name:'接单大厅'}).click()
  await page.getByRole('link',{name:/测试接单/}).click()
  await expect(page.getByRole('button',{name:'接单',exact:true})).toBeVisible()
  expect(historyReads).toBe(0)
  await page.getByRole('button',{name:'接单',exact:true}).click()
  await expect(page.getByRole('button',{name:'确认接单'})).toBeDisabled()
  await page.getByRole('textbox',{name:'接单验证码'}).fill('123456')
  await page.getByRole('button',{name:'确认接单'}).click()
  await expect(page.getByText('已接单',{exact:true})).toBeVisible()
  expect(writes).toBe(1)
  expect(historyReads).toBeGreaterThan(0)
})

test('a rejected teammate is not selected again when the server offers a replacement candidate',async({page})=>{
  let rejected=false,inviteCreated=false
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':player','player-fixture'))
  await fixtureApi(page,route=>{
    expect(route.request().headers().authorization).toBe('Bearer player-fixture')
    const p=path(route)
    if(p.endsWith('/invite-list'))return ok(route,[{id:4,orderId:21,playerId:7,fromNickname:'队长',status:rejected?'REJECTED':'INVITED'}])
    if(p.endsWith('/reject-invite')){rejected=true;return ok(route,null)}
    if(p.endsWith('/teammate/available')){
      expect(rejected).toBe(true)
      return ok(route,{players:{records:[{id:8,nickname:'新队友'}],pages:1}})
    }
    if(p.endsWith('/invite-teammate')){
      expect(route.request().postDataJSON()).toEqual({inviteePlayerId:8,splitType:'FIFTY_FIFTY'})
      inviteCreated=true;return ok(route,null)
    }
    if(p.endsWith('/profile'))return ok(route,{id:2,status:'ACTIVE',isOnline:1})
    if(p.endsWith('/work/21'))return ok(route,{id:21,orderNo:'O21',status:'ACCEPTED',playerId:2,teammates:
      [{id:4,playerId:7,nickname:'原队友',status:'REJECTED'},...(inviteCreated?[{id:5,playerId:8,nickname:'新队友',status:'INVITED'}]:[])]})
    if(p.endsWith('/progress'))return ok(route,[])
    return route.fulfill({status:404,json:{code:404}})
  })
  await page.goto('/#/pages-player/invite/list')
  await page.getByRole('button',{name:'拒绝邀请'}).click()
  await page.getByRole('button',{name:'确认拒绝'}).click()
  await expect(page.getByText('已拒绝',{exact:true})).toBeVisible()
  await page.goto('/#/pages-player/order/detail?id=21')
  await page.getByRole('link',{name:'邀请队友'}).click()
  await page.getByRole('button',{name:/新队友/}).click()
  await page.getByRole('button',{name:'确认发送邀请'}).click()
  await expect(page.getByText('新队友 · 待接受')).toBeVisible()
  expect(inviteCreated).toBe(true)
})
