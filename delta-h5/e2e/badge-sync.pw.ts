import {expect,type Page,type WebSocketRoute} from '@playwright/test'
import {fixtureApi,test} from './apiFixture'
import {homeBootstrap} from './fixtures/homeBootstrap'

type Actor='user'|'player'
async function isolate(page:Page,width:number,roles:Actor[]){
  await page.setViewportSize({width,height:780})
  await page.addInitScript(roles=>{
    if(sessionStorage.getItem('badge-seeded'))return
    sessionStorage.setItem('badge-seeded','1')
    for(const r of roles)localStorage.setItem('delta-h5:session:'+location.host+':'+r,'fixture-'+r)
  },roles)
  const state={system:1,chat:4,invite:1,relay:2,accept:3,taskUnread:2,deny:false,expire:false,failWrite:false}
  const writes:string[]=[],errors:string[]=[],sockets:Actor[]=[],reads:Actor[]=[]
  let socket:WebSocketRoute|undefined
  page.on('pageerror',e=>errors.push(e.message))
  await page.routeWebSocket('**/ws/chat',ws=>ws.onMessage(raw=>{
    const p=JSON.parse(String(raw))
    if(p.type==='ping'){ws.send('{"type":"pong"}');return}
    const actor=p.chatRole.toLowerCase() as Actor
    expect(roles).toContain(actor)
    expect(['fixture-'+actor,'fixture-next']).toContain(p.token)
    sockets.push(actor);ws.send('{"type":"auth","success":true}');socket=ws
  }))
  await fixtureApi(page,async r=>{
    const req=r.request(),url=new URL(req.url()),path=url.pathname.slice(4),auth=req.headers().authorization
    const actor=auth==='Bearer fixture-player'?'player':auth==='Bearer fixture-user'||auth==='Bearer fixture-next'?'user':undefined
    const ok=(data:unknown)=>r.fulfill({json:{code:200,data}})
    if(path==='/product/flash-sale/home'){expect(auth).toBeUndefined();return ok({serverNow:Date.now(),items:[]})}
    if(path==='/public/bootstrap')return ok(homeBootstrap())
    if(['/system/config/site','/product/flash-sale/active','/system/notice/active','/app/display/purchase-feed','/product/recommend/categories'].includes(path)){
      expect(auth).toBeUndefined();return ok(path==='/system/config/site'?{}:[])
    }
    expect(roles,path).toContain(actor)
    if(path==='/workbench/summary'){
      expect(req.method()).toBe('GET');reads.push(actor!)
      if(state.deny||state.expire)return r.fulfill({json:{code:state.expire?401:403}})
      const categories=(actor==='player'?[['ACCEPT',state.accept],['INVITE',state.invite],['RELAY_ACCEPT',state.relay]]:[['PAY',1],['CONFIRM',2]])
        .map(([kind,pending])=>({kind,pending,unread:Math.min(Number(pending),state.taskUnread)}))
      return ok({systemUnread:state.system,chatUnread:auth==='Bearer fixture-next'?9:state.chat,categories})
    }
    if(path.startsWith('/player/') && path!=='/player/apply/status')expect(actor).toBe('player')
    if(req.method()==='POST'){
      writes.push(path)
      if(state.failWrite)return r.fulfill({json:{code:403,msg:'无权执行'}})
      if(path==='/message/read/7'||path==='/message/read-all')state.system=0
      else if(path==='/workbench/read'||path==='/workbench/read-all')state.taskUnread=0
      else if(path==='/player/order/14/reject-invite'){expect(req.postDataJSON()).toEqual({memberId:24});state.invite=0}
      else if(path==='/common/chat/message/read')state.chat=0
      else throw Error('Unexpected write '+path)
      return ok(1)
    }
    if(path==='/message/list')return ok({records:[{id:7,title:'订单提醒',isRead:state.system?0:1}],pages:1})
    if(path==='/player/profile')return ok({id:8,nickname:'夹具打手',status:'ACTIVE',isOnline:1})
    if(path==='/player/home')return ok({})
    if(path==='/player/work/my'||path==='/order/my')return ok({records:[],pages:1})
    if(path==='/player/order/invite-list')return ok(state.invite?[{id:24,orderId:14,fromNickname:'测试队长',status:'INVITED'}]:[])
    if(path==='/player/apply/status')return ok({registered:true,status:'ACTIVE'})
    if(path==='/user/profile')return ok({id:7,nickname:'夹具客户'})
    if(path==='/user/wallet'||path==='/user/membership')return ok({})
    if(path==='/workbench/tasks'){
      const k=url.searchParams.get('kind')
      return ok({tasks:[{id:'14',kind:k||'PAY',title:k==='RELAY_ACCEPT'?'接力订单':'待支付订单',version:'1',unread:!!state.taskUnread}],hasMore:false})
    }
    if(path==='/common/chat/session/list')return ok([{id:12,targetName:'测试会话',unreadCount:state.chat}])
    throw Error('Unexpected read '+path)
  })
  return {state,sockets,reads,writes,errors,push:(packet:object)=>socket!.send(JSON.stringify(packet))}
}
async function fits(page:Page,width:number){
  expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width)
}
for(const width of [320,390]){
  test('客户通知、会话、待办与账户快捷入口 '+width,async({page},info)=>{
    const f=await isolate(page,width,['user'])
    await page.goto('/')
    const bell=page.getByRole('link',{name:'通知',exact:true})
    await expect(bell).toHaveAccessibleDescription('1条未读系统通知')
    await expect.poll(()=>f.sockets.length).toBe(1)
    f.state.chat=123;f.push({type:'TEXT',id:1,sessionId:12})
    const nav=page.getByRole('navigation',{name:'主导航'})
    await expect(nav.locator('.tab-badge')).toHaveText('99+')
    await fits(page,width);await page.screenshot({path:info.outputPath('home.png')})
    await bell.click();const tab=page.locator('.notice-tabs a').first()
    await expect(tab.locator('.badge-count')).toHaveText('1')
    f.state.failWrite=true;await page.getByRole('button',{name:'标为已读',exact:true}).click()
    await expect(page.getByRole('alert')).toContainText('无权');await expect(tab.locator('.badge-count')).toHaveText('1')
    f.state.failWrite=false;await page.getByRole('button',{name:'全部标为已读'}).click()
    await expect(tab.locator('.badge-count')).toHaveCount(0)
    await page.goBack();await expect(bell.locator('i')).toHaveCount(0)
    await nav.getByRole('link',{name:'消息',exact:true}).click()
    await expect(page.locator('.conversation .unread')).toHaveText('99+')
    await page.getByRole('button',{name:'全部已读'}).click()
    await expect(nav.locator('.tab-badge')).toHaveCount(0)
    await nav.getByRole('link',{name:'我的',exact:true}).click()
    await expect(page.locator('.order-shortcuts .badge-count')).toHaveText(['1','2'])
    await expect(page.getByRole('link',{name:/待办事项/}).locator('.badge-count')).toHaveText('3')
    await fits(page,width);await page.screenshot({path:info.outputPath('account.png')})
    await page.getByRole('link',{name:/待办事项/}).click()
    await page.getByRole('button',{name:'标为已读',exact:true}).click()
    await expect(page.getByRole('button',{name:'标为已读',exact:true})).toHaveCount(0)
    await page.goBack();await expect(page.getByRole('link',{name:/待办事项/}).locator('.badge-count')).toHaveText('3')
    expect(f.sockets).toEqual(['user']);expect(f.errors).toEqual([])
  })
  test('打手普通指派、接力、邀请：已读不等于办结 '+width,async({page},info)=>{
    const f=await isolate(page,width,['player','user'])
    await page.goto('/work/player')
    const relay=page.getByRole('link',{name:/^待接力/}),invite=page.getByRole('link',{name:/^协同邀请/})
    await expect(relay.locator('.badge-count')).toHaveText('2')
    await expect(page.getByRole('link',{name:/^待接单/}).locator('.badge-count')).toHaveText('3')
    await expect(page.getByRole('link',{name:/^我的接单/}).locator('.badge-count')).toHaveText('5')
    await fits(page,width);await page.screenshot({path:info.outputPath('player.png'),fullPage:true})
    await relay.click();await expect(page.getByRole('link',{name:'去处理'})).toHaveAttribute('href','/work/player/orders/14')
    await page.getByRole('button',{name:'标为已读'}).click()
    await expect(page.getByRole('button',{name:'标为已读'})).toHaveCount(0)
    await page.goBack();await expect(relay.locator('.badge-count')).toHaveText('2')
    await invite.click();await expect(page.getByRole('button',{name:/收到的/}).locator('.badge-count')).toHaveText('1')
    await page.getByRole('button',{name:'拒绝邀请'}).click()
    await page.getByRole('button',{name:'确认拒绝'}).click()
    await expect(page.getByRole('button',{name:/收到的/}).locator('.badge-count')).toHaveCount(0)
    await page.goBack();await expect(invite.locator('.badge-count')).toHaveCount(0)
    expect(f.sockets).toEqual(['player']);expect(f.reads.every(x=>x==='player')).toBe(true)
    f.state.relay=0;f.push({type:'workbench_changed',pending:999})
    await expect(relay).toHaveCount(0)
    await page.getByRole('link',{name:'返回用户端'}).click()
    await expect(page.locator('.order-shortcuts .badge-count')).toHaveText(['1','2'])
    expect(f.reads.at(-1)).toBe('user');expect(f.errors).toEqual([])
  })
}
test('拒绝与过期只清当前身份，跨标签切账号丢弃慢读取；游客不建连接',async({page,context})=>{
  const f=await isolate(page,320,['user','player'])
  await page.goto('/account');await expect(page.locator('.tab-badge')).toHaveText('4')
  const other=await context.newPage()
  await other.route('**/badge-test-blank',r=>r.fulfill({contentType:'text/html',body:'<title>同源夹具</title>'}))
  await other.goto('/badge-test-blank')
  await expect.poll(()=>f.sockets.length).toBe(1)
  const slow=page.waitForRequest('**/api/workbench/summary')
  let release!:()=>void;const gate=new Promise<void>(done=>release=done)
  await page.route('**/api/workbench/summary',async r=>{
    if(r.request().headers().authorization!=='Bearer fixture-user')return r.fallback()
    await gate;await r.fulfill({json:{code:200,data:{chatUnread:80}}}).catch(()=>{})
  })
  f.push({type:'workbench_changed'});await slow
  await other.evaluate(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','fixture-next'))
  await expect(page.locator('.tab-badge')).toHaveText('9');release()
  await expect(page.locator('.tab-badge')).toHaveText('9')
  f.state.deny=true;f.push({type:'workbench_changed'})
  await expect(page.locator('.tab-badge')).toHaveCount(0)
  expect(await other.evaluate(()=>!!localStorage.getItem('delta-h5:session:'+location.host+':user'))).toBe(true)
  f.state.deny=false;f.state.chat=8;await page.evaluate(()=>document.dispatchEvent(new Event('visibilitychange')))
  await expect(page.locator('.tab-badge')).toHaveText('9')
  f.state.expire=true;f.push({type:'workbench_changed'})
  await expect(page.getByRole('link',{name:'登录账号'})).toBeVisible()
  expect(await other.evaluate(()=>!!localStorage.getItem('delta-h5:session:'+location.host+':player'))).toBe(true)
  const nr=f.reads.length,ns=f.sockets.length
  await page.getByRole('navigation',{name:'主导航'}).getByRole('link',{name:'首页'}).click()
  await expect(page.getByRole('link',{name:'通知',exact:true})).toBeVisible()
  expect(f.reads.length).toBe(nr);expect(f.sockets.length).toBe(ns);expect(f.errors).toEqual([])
})
