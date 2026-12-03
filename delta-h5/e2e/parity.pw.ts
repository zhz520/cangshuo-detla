import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect,type Page,type Route,type WebSocketRoute } from '@playwright/test'
import { fixtureApi,test } from './apiFixture'
const ok=(r:Route,data?:unknown)=>r.fulfill({json:{code:200,data}})
const fail=(r:Route,status:number,msg:string)=>r.fulfill({status,json:{code:status,msg}})
const pathname=(r:Route)=>new URL(r.request().url()).pathname
const login=(page:Page,role='user')=>page.addInitScript(r=>localStorage.setItem('delta-h5:session:'+location.host+':'+r,r+'-e2e'),role)
test('authorized order chat sends text and uploads image; live hints reload only the authorized room',async({page})=>{
  await login(page)
  let socket:WebSocketRoute|undefined
  const auth:string[]=[]
  const records:Array<{id:number;senderType:string;type:string;content:string}>=[]
  let reads=0, sends=0, uploads=0, opened=0, removed=0
  await page.route('**/file/test.webp',r=>r.fulfill({contentType:'image/png',body:Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII=','base64')}))
  await page.routeWebSocket('**/ws/chat',ws=>{
    socket=ws
    ws.onMessage(raw=>{
      const packet=JSON.parse(String(raw))
      if(packet.type==='auth'){auth.push(packet.chatRole+':'+packet.token);ws.send('{"type":"auth","success":true}')}
    })
  })
  await fixtureApi(page,r=>{
    const p=pathname(r),q=new URL(r.request().url()).searchParams
    if(p.endsWith('/config/site'))return ok(r,{chat_sms_remind_enabled:'true'})
    if(!p.includes('/common/'))return ok(r,{})
    expect(r.request().headers().authorization).toBe('Bearer user-e2e')
    if(p.endsWith('/session/by-order/71')){opened++;return ok(r,{id:7,status:'ACTIVE',targetType:'PLAYER',targetName:'测试打手'})}
    if(p.endsWith('/session/7'))return ok(r,{id:7,status:'ACTIVE',targetType:'PLAYER',targetName:'测试打手'})
    if(p.endsWith('/message/list')){reads++;expect(q.get('sessionId')).toBe('7');return ok(r,{pages:1,records:[...records].reverse()})}
    if(p.endsWith('/file/upload')){uploads++;return ok(r,'/file/test.webp')}
    if(p.endsWith('/message/send')){
      sends++
      const body=r.request().postDataJSON()
      expect(body.sessionId).toBe('7')
      expect(q.get('chatRole')).toBe('USER')
      records.push({id:records.length+1,senderType:'USER',type:body.type,content:body.content})
      return ok(r)
    }
    if(p.endsWith('/sms-reminder')){
      removed++
      expect(r.request().postDataJSON()).toEqual({sessionId:'7',reminderCode:'CS_MESSAGE_REMINDER'})
      return ok(r)
    }
    return fail(r,404,'找不到接口')
  })
  await page.goto('/#/pages/chat/room?orderId=71&chatRole=PLAYER')
  await expect(page.getByRole('heading',{name:'测试打手'})).toBeVisible()
  await expect.poll(()=>auth).toEqual(['USER:user-e2e'])
  await page.getByRole('textbox',{name:'消息',exact:true}).fill('第一条消息')
  await page.getByRole('button',{name:'发送',exact:true}).click()
  await expect(page.getByText('第一条消息',{exact:true})).toBeVisible()
  await page.getByLabel('发图片').setInputFiles({name:'sample.webp',mimeType:'image/webp',buffer:Buffer.from('placeholder')})
  await expect(page.getByAltText('聊天图片')).toHaveAttribute('src','/file/test.webp')
  expect(uploads).toBe(1);expect(sends).toBe(2);expect(opened).toBe(1)
  const before=reads
  socket!.send(JSON.stringify({id:29,sessionId:195,type:'TEXT',content:'其他会话不进入界面'}))
  await expect.poll(()=>reads,{timeout:600}).toBe(before)
  records.push({id:3,senderType:'PLAYER',type:'TEXT',content:'来自打手的消息'})
  socket!.send(JSON.stringify({id:3,sessionId:7,type:'TEXT',content:'只信 HTTP'}))
  await expect(page.getByText('来自打手的消息')).toBeVisible()
  await expect(page.getByText('只信 HTTP')).toHaveCount(0)
  await page.getByRole('button',{name:'发送短信提醒'}).click()
  const prompt=page.getByRole('dialog',{name:'确认给对方发送短信提醒？'})
  await expect(prompt.getByRole('button',{name:'取消'})).toBeFocused()
  await page.keyboard.press('Escape')
  await expect(prompt).not.toBeVisible()
  expect(removed).toBe(0)
  await page.getByRole('button',{name:'发送短信提醒'}).click()
  await prompt.getByRole('button',{name:'发送提醒',exact:true}).click()
  await expect(page.getByText('短信提醒已提交')).toBeVisible()
  expect(removed).toBe(1)
  socket!.close()
  await expect(page.getByRole('button',{name:'重连实时消息'})).toBeVisible()
})
test('player chat hides disabled SMS controls and reconciles a stale confirmation without resending',async({page})=>{
  await login(page,'player')
  let enabled=false, attempts=0
  await page.routeWebSocket('**/ws/chat',ws=>ws.onMessage(()=>ws.send('{"type":"auth","success":true}')))
  await fixtureApi(page,r=>{
    const p=pathname(r)
    if(p.endsWith('/config/site'))return ok(r,{chat_sms_remind_enabled:String(enabled)})
    if(p.endsWith('/session/7'))return ok(r,{id:7,status:'ACTIVE',targetType:'USER',targetName:'测试买家'})
    if(p.endsWith('/message/list'))return ok(r,{records:[],pages:1})
    if(p.endsWith('/sms-reminder')){
      attempts++
      expect(r.request().postDataJSON()).toEqual({sessionId:'7',reminderCode:'PLAYER_FINISH_ORDER'})
      return fail(r,403,'聊天短信提醒已关闭')
    }
    return ok(r,{})
  })
  const send=page.getByRole('button',{name:'发送短信提醒'}), template=page.getByLabel('短信内容')
  await page.goto('/work/player/messages/7')
  await expect(page.getByRole('heading',{name:'测试买家'})).toBeVisible()
  await expect(send).toHaveCount(0)
  await expect(template).toHaveCount(0)
  expect(attempts).toBe(0)
  enabled=true
  await page.reload()
  await expect(send).toBeVisible()
  await template.selectOption('PLAYER_FINISH_ORDER')
  await send.click()
  enabled=false
  await page.getByRole('dialog').getByRole('button',{name:'发送提醒',exact:true}).click()
  await expect(page.getByText('聊天短信提醒已关闭',{exact:true})).toBeVisible()
  await expect(send).toHaveCount(0)
  await expect(template).toHaveCount(0)
  expect(attempts).toBe(1)
})

test('customer service closes and rates an authorized room and never retries an unknown send',async({page})=>{
  await login(page)
  await page.routeWebSocket('**/ws/chat',ws=>ws.onMessage(()=>ws.send('{"type":"auth","success":true}')))
  let status='ACTIVE',rating=0,sends=0
  await fixtureApi(page,r=>{
    const p=pathname(r)
    if(p.endsWith('/session/7'))return ok(r,{id:7,targetType:'CS',targetName:'值班客服',status,rating})
    if(p.endsWith('/message/list'))return ok(r,{records:[],pages:1})
    if(p.endsWith('/message/send')){sends++;return r.abort()}
    if(p.endsWith('/session/7/close')){status='CLOSED';return ok(r)}
    if(p.endsWith('/session/7/rate')){rating=r.request().postDataJSON().rating;return ok(r)}
    return ok(r,{})
  })
  await page.goto('/messages/7')
  await page.getByRole('textbox',{name:'消息',exact:true}).fill('网络异常用例')
  await page.getByRole('button',{name:'发送',exact:true}).click()
  await expect(page.getByText(/未能确认消息是否发出/)).toBeVisible()
  await page.getByRole('button',{name:'核对聊天记录'}).click()
  expect(sends).toBe(1)
  await page.getByRole('button',{name:'结束会话'}).click()
  const prompt=page.getByRole('dialog',{name:'结束这次客服会话？'})
  await prompt.getByRole('button',{name:'取消'}).click()
  expect(status).toBe('ACTIVE')
  await expect(prompt).toHaveCount(0)
  await expect(page.getByRole('button',{name:'结束会话',exact:true})).toBeFocused()
  await page.getByRole('button',{name:'结束会话',exact:true}).click()
  await prompt.getByRole('button',{name:'结束会话',exact:true}).click()
  await expect(page.getByRole('button',{name:'发送',exact:true})).toHaveCount(0)
  await page.getByLabel('客服评分').selectOption('4')
  await page.getByRole('button',{name:'提交评价'}).click()
  await expect(page.getByText('评价已提交')).toBeVisible()
  expect(rating).toBe(4)
})
test('player chat lists unread messages and clears only current role while live refresh works',async({page})=>{
  await login(page,'player')
  let socket:WebSocketRoute|undefined, unread=1
  const marked:string[]=[]
  await page.routeWebSocket('**/ws/chat',ws=>{
    socket=ws;ws.onMessage(raw=>{
      const packet=JSON.parse(String(raw))
      expect(packet).toEqual({type:'auth',chatRole:'PLAYER',token:'player-e2e'})
      ws.send('{"type":"auth","success":true}')
    })
  })
  await fixtureApi(page,r=>{
    const q=new URL(r.request().url()).searchParams
    if(pathname(r).includes('/common/chat/')){
      expect(r.request().headers().authorization).toBe('Bearer player-e2e')
      expect(q.get('chatRole')).toBe('PLAYER')
    }
    if(pathname(r).endsWith('/session/list'))return ok(r,[{id:7,targetName:'测试买家',lastMessage:unread>1?'新消息':'旧消息',unreadCount:unread},{id:8,targetName:'另一个买家',unreadCount:0}])
    if(pathname(r).endsWith('/message/read')){marked.push(q.get('sessionId')!);unread=0;return ok(r,2)}
    return ok(r,{})
  })
  await page.goto('/work/player/messages')
  await expect(page.getByText('旧消息')).toBeVisible()
  await expect.poll(()=>!!socket).toBe(true)
  unread=2;socket!.send(JSON.stringify({id:7,sessionId:7,type:'TEXT'}))
  await expect(page.getByText('新消息')).toBeVisible()
  await page.getByRole('button',{name:'全部已读'}).click()
  await expect(page.getByRole('button',{name:'全部已读'})).toBeDisabled()
  expect(marked).toEqual(['7'])
})
test('repeat order reloads owned source and whitelists current fields; designated quote changes must be reconfirmed',async({page})=>{
  await login(page)
  const posted:unknown[]=[]
  let chosenReads=0, quoteCalls=0
  await fixtureApi(page,r=>{
    const p=pathname(r),q=new URL(r.request().url()).searchParams
    if(p.endsWith('/config/site'))return ok(r,{order_purchase_enabled:'true'})
    if(p.endsWith('/order/52')){
      expect(r.request().headers().authorization).toBe('Bearer user-e2e')
      return ok(r,{productId:12,status:'CONFIRMED',amount:1,couponId:717,specInfo:'旧订单的规格备注',extraFields:'{"服务器":"一区","废弃字段":"绝不能复制"}'})
    }
    if(p.endsWith('/product/12'))return ok(r,{categoryId:3})
    if(p.endsWith('/form-fields'))return ok(r,[{id:9,fieldLabel:'服务器',fieldType:'SELECT',required:1,options:'一区,二区'}])
    if(p.endsWith('/app/players/categories'))return ok(r,[{id:19,name:'金牌'}])
    if(p.endsWith('/available-players'))return ok(r,{players:{records:[{id:11,nickname:'满单打手',activeOrders:5,isOnline:1},{id:18,nickname:'可选打手',activeOrders:1,isOnline:1},{id:19,nickname:'离线打手',activeOrders:1,isOnline:0}],pages:1},maxConcurrent:5})
    if(p.endsWith('/coupons/mine')||p.endsWith('/game-info/list/3'))return ok(r,[])
    if(p.endsWith('/order/quote')){
      expect(q.get('productId')).toBe('12')
      expect(q.get('couponId')).toBeNull()
      quoteCalls++
      const player=q.get('designatedPlayerId'),level=q.get('playerLevelId')
      const amount=player?(++chosenReads===1?'63.00':'64.00'):level?'58.00':'50.00'
      return ok(r,{productId:12,productName:'现价商品',amount,designatedPlayerId:player,playerLevelId:level})
    }
    if(p.endsWith('/api/order')&&r.request().method()==='POST'){posted.push(r.request().postDataJSON());return ok(r,{id:99})}
    if(p.endsWith('/order/99'))return ok(r,{id:99,status:'PENDING_PAYMENT',amount:64})
    return ok(r,{})
  })
  await page.goto('/#/pages/order/create?repeatOrderId=52&productId=999&amount=1')
  await expect(page).toHaveURL(/\/checkout\/repeat\/52$/)
  await expect(page.getByText('应付金额 ¥50.00')).toBeVisible()
  await expect(page.getByLabel('服务器（必填）')).toHaveValue('一区')
  await expect(page.getByText('废弃字段')).toHaveCount(0)
  await page.getByLabel('派单方式').selectOption({label:'金牌'})
  await expect(page.getByText('应付金额 ¥58.00')).toBeVisible()
  await page.getByRole('button',{name:'选择指定打手'}).click()
  await expect(page.getByRole('button',{name:'已满单：满单打手'})).toBeDisabled()
  await expect(page.getByRole('button',{name:'未上线：离线打手'})).toBeDisabled()
  await page.getByRole('button',{name:'选择 可选打手'}).click()
  await expect(page.getByText('应付金额 ¥63.00')).toBeVisible()
  await page.getByRole('button',{name:'提交订单'}).click()
  await expect(page.getByRole('alert')).toHaveText('价格已变化，请核对新金额后重新提交')
  expect(posted).toHaveLength(0)
  await page.getByRole('button',{name:'提交订单'}).click()
  await expect(page).toHaveURL(/\/orders\/99\/pay$/)
  expect(quoteCalls).toBeGreaterThanOrEqual(5)
  expect(posted).toEqual([{productId:'12',amount:'64.00',quantity:1,extraFields:{服务器:'一区'},designatedPlayerId:'18',specInfo:'旧订单的规格备注'}])
})
test('catalog applies legacy filters, paginates and carries designated player to the next page',async({page})=>{
  const calls:{query:string|null;category:string|null;sort:string|null;page:string|null}[]=[]
  await fixtureApi(page,r=>{
    const p=pathname(r),q=new URL(r.request().url()).searchParams
    if(p.endsWith('/product/category/tree'))return ok(r,[{id:1,name:'对抗',children:[{id:2,name:'双排'}]}])
    if(p.endsWith('/product/list')){
      calls.push({query:q.get('keyword'),category:q.get('categoryId'),sort:q.get('orderBy'),page:q.get('pageNum')})
      const next=q.get('pageNum')==='2'
      return ok(r,{records:[{id:next?24:17,name:next?'第二页服务':'第一页服务',price:15}],pages:2})
    }
    return ok(r,{})
  })
  await page.goto('/#/pages/product/list?categoryId=2&playerId=45')
  await expect(page.getByRole('link',{name:/第一页服务/})).toHaveAttribute('href','/products/17?player=45')
  await page.getByRole('button',{name:'加载更多服务'}).click()
  await expect(page.getByRole('link',{name:/第二页服务/})).toBeVisible()
  expect(calls.at(-1)).toEqual({query:null,category:'2',sort:'sort',page:'2'})
  await page.getByRole('link',{name:'搜索商品'}).click()
  await page.getByLabel('服务名称').fill('护航')
  await page.getByRole('button',{name:'搜索',exact:true}).click()
  await expect.poll(()=>calls.at(-1)).toEqual({query:'护航',category:'2',sort:'sort',page:'1'})
  await page.getByLabel('排序').selectOption('price_desc')
  await expect.poll(()=>calls.at(-1)).toEqual({query:'护航',category:'2',sort:'price_desc',page:'1'})
  await expect(page.getByRole('link',{name:/第二页服务/})).toHaveCount(0)
})
test('only a maintenance marker triggers the maintenance page and recovery is status-driven',async({page})=>{
  let planned=false,ready=false
  await fixtureApi(page,r=>{
    const p=pathname(r)
    if(p.endsWith('/product/category/tree'))return planned
      ?r.fulfill({status:503,json:{code:503,msg:'维护中',maintenance:true}})
      :fail(r,503,'商品服务暂不可用')
    if(p.endsWith('/maintenance/status'))return ok(r,{suspended:!ready,updating:false})
    if(p==='/api/public/bootstrap')return ok(r,homeBootstrap())
    return ok(r,{})
  })
  await page.goto('/catalog')
  await expect(page.getByRole('alert')).toHaveText(/商品服务暂不可用/)
  await expect(page).toHaveURL(/\/catalog$/)
  planned=true
  await page.getByRole('button',{name:'重试'}).first().click()
  await expect(page).toHaveURL(/\/maintenance$/)
  await page.getByRole('button',{name:'检查是否恢复'}).click()
  await expect(page.getByText('服务暂未恢复')).toBeVisible()
  planned=false;ready=true
  await page.getByRole('button',{name:'检查是否恢复'}).click()
  await expect(page).toHaveURL(/\/$/)
})
test('player workbench consumes realtime hints and player inbox read never uses user credentials',async({page})=>{
  await login(page,'player');await login(page)
  let socket:WebSocketRoute|undefined, hasTask=false, marked=0
  await page.routeWebSocket('**/ws/chat',ws=>{
    ws.onMessage(raw=>{
      const packet=JSON.parse(String(raw))
      if(packet.type==='ping'){ws.send('{"type":"pong"}');return}
      expect(packet.type).toBe('auth')
      expect(packet.chatRole).toBe('PLAYER')
      ws.send('{"type":"auth","success":true}')
      socket=ws // WebSocket preserves frame order; only push after the auth acknowledgement.
    })
  })
  await fixtureApi(page,r=>{
    const p=pathname(r)
    if(p.includes('/workbench/')||p.includes('/message/'))expect(r.request().headers().authorization).toBe('Bearer player-e2e')
    if(p.endsWith('/workbench/tasks'))return ok(r,{tasks:hasTask?[{id:'deposit',title:'押金需补缴',kind:'DEPOSIT',unread:true}]:[],hasMore:false})
    if(p.endsWith('/message/list'))return ok(r,{records:[{id:17,title:'提现已完成',isRead:marked,bizType:'WITHDRAW_COMPLETED'}],pages:1})
    if(p.endsWith('/message/read-all')){
      expect(new URL(r.request().url()).searchParams.get('userType')).toBe('PLAYER');marked=1;return ok(r)
    }
    return ok(r,{})
  })
  await page.goto('/work/tasks?role=player')
  await expect(page.getByRole('heading',{name:'打手待办'})).toBeVisible()
  await expect(page.getByText('暂无内容',{exact:true})).toBeVisible()
  await expect.poll(()=>!!socket).toBe(true)
  hasTask=true;socket!.send('{"type":"workbench_changed"}')
  await expect(page.getByText('押金需补缴')).toBeVisible()
  await expect(page.getByRole('link',{name:'去处理'})).toHaveAttribute('href','/work/player/withdraw')
  await page.goto('/work/player/inbox')
  await expect(page.getByRole('link',{name:'查看处理状态'})).toHaveAttribute('href','/work/player/withdraw/history')
  await page.getByRole('button',{name:'全部标为已读'}).click()
  await expect(page.getByRole('button',{name:'全部标为已读'})).toHaveCount(0)
  expect(marked).toBe(1)
})
test('player homepage voice is previewed before upload and submitted for review with its duration',async({page})=>{
  await login(page,'player')
  let uploads=0, changes=0
  const media=Buffer.alloc(8044)
  media.write('RIFF',0);media.writeUInt32LE(8036,4);media.write('WAVEfmt ',8)
  media.writeUInt32LE(16,16);media.writeUInt16LE(1,20);media.writeUInt16LE(1,22)
  media.writeUInt32LE(8000,24);media.writeUInt32LE(8000,28);media.writeUInt16LE(1,32);media.writeUInt16LE(8,34)
  media.write('data',36);media.writeUInt32LE(8000,40);media.fill(128,44)
  await fixtureApi(page,r=>{
    const p=pathname(r)
    if(p.endsWith('/player/profile'))return ok(r,{id:19,nickname:'主页测试',status:'ACTIVE'})
    if(p.endsWith('/revisions'))return ok(r,[])
    if(p.endsWith('/profile-audio')){
      uploads++
      expect(r.request().headers().authorization).toBe('Bearer player-e2e')
      expect(r.request().postData()).toContain('filename="voice.wav"')
      return ok(r,'/file/voice.wav')
    }
    if(p.endsWith('/player/homepage')){
      changes++
      expect(r.request().method()).toBe('PUT')
      expect(r.request().postDataJSON()).toMatchObject({voiceUrl:'/file/voice.wav',voiceDuration:1})
    }
    return ok(r,{})
  })
  await page.goto('/work/player/homepage')
  await page.getByLabel('选择音频文件').setInputFiles({name:'untitled.wav',mimeType:'audio/wav',buffer:media})
  await expect(page.getByLabel('待上传语音试听')).toBeVisible()
  expect(uploads).toBe(0)
  await expect(page.getByRole('button',{name:'提交主页审核'})).toBeDisabled()
  await page.getByRole('button',{name:'使用这段语音'}).click()
  await expect(page.getByLabel('当前表单语音').locator('audio')).toHaveAttribute('src','/file/voice.wav')
  await page.getByRole('button',{name:'提交主页审核'}).click()
  await expect(page.getByText(/已提交审核，当前主页保留原资料/)).toBeVisible()
  expect(uploads).toBe(1);expect(changes).toBe(1)
})
test('official deposit callback retains the verified invite and does not submit enrollment or charge again',async({page})=>{
  await login(page)
  let depositSatisfied=false, enrollment=false, payments=0, submissions=0
  const invite='invite-test-1234'
  await fixtureApi(page,r=>{
    const p=pathname(r)
    if(p.endsWith('/config/site'))return ok(r,{wx_pay_enabled:'true',wx_pay_official_enabled:'true'})
    if(p.endsWith('/wechat/security'))return ok(r,{phoneBound:true,phone:'131****0000'})
    if(p.endsWith('/player/apply/status'))return ok(r,{registered:enrollment,status:enrollment?'PENDING':undefined,depositSatisfied})
    if(p.endsWith('/player/invitations/'+invite))return ok(r,{name:'测试邀请'})
    if(p.endsWith('/pay/player-deposit/official')){
      payments++
      expect(r.request().postDataJSON()).toEqual({scene:'APPLY',invitationToken:invite})
      return ok(r,{authorizeUrl:'https://open.weixin.qq.com/connect/oauth2/authorize?state=123456#wechat_redirect'})
    }
    if(p.endsWith('/common/file/upload'))return ok(r,'/file/test-avatar.png')
    if(p.endsWith('/player/apply')&&r.request().method()==='POST'){
      expect(r.request().headers().authorization).toBe('Bearer user-e2e')
      expect(r.request().postDataJSON()).toMatchObject({invitationToken:invite,privacyAccepted:true,avatar:'/file/test-avatar.png'})
      submissions++;enrollment=true
    }
    return ok(r,{})
  })
  await page.goto('/work/player/apply?invite='+invite)
  await expect(page.getByText('入驻邀请：测试邀请')).toBeVisible()
  await page.getByRole('button',{name:'微信缴纳押金'}).click()
  await expect(page.getByAltText('入驻押金二维码')).toBeVisible()
  expect(payments).toBe(1);expect(submissions).toBe(0)
  depositSatisfied=true
  await page.goto('/#/pages-player/apply/index?depositReturn=1')
  await expect(page.getByText('入驻邀请：测试邀请')).toBeVisible()
  await page.getByLabel('接单名').fill('测试昵称')
  await page.getByLabel('真实姓名').fill('测试人员')
  await page.getByLabel('头像').setInputFiles({name:'test.png',mimeType:'image/png',buffer:Buffer.from('synthetic')})
  await page.getByLabel('我同意用户协议与隐私政策').check()
  await page.getByRole('button',{name:'提交审核'}).click()
  await expect(page.getByText('申请审核中')).toBeVisible()
  expect(submissions).toBe(1);expect(payments).toBe(1)
})
test('active flash price uses the authorized storefront response and remembered claims cannot purchase',async({page})=>{
  await login(page)
  let claimed=false
  await fixtureApi(page,r=>{
    const p=pathname(r)
    if(p.endsWith('/app/product/41'))return ok(r,{product:{id:41,name:'秒杀测试',price:100,serviceContent:'服务简介',description:'<p>服务详情</p>'}})
    if(p.endsWith('/system/config/site'))return ok(r,{order_purchase_enabled:'true'})
    if(p.endsWith('/product/flash-sale/active')){
      expect(r.request().headers().authorization).toBe('Bearer user-e2e')
      const serverNow=Date.now()
      return ok(r,{id:8,active:true,state:'LIVE',serverNow,startsAtMs:serverNow-1000,endsAtMs:serverNow+60_000,price:'9.90',remainingStock:3,claimed})
    }
    if(p.endsWith('/review/product/41'))return ok(r,{records:[{id:7,rating:5,content:'服务评价样例'}],pages:1})
    return ok(r,[])
  })
  await page.goto('/products/41?player=50')
  await expect(page.getByText('秒杀 ¥9.90 · 剩余 3 份')).toBeVisible()
  await expect(page.getByText('服务评价样例')).toBeVisible()
  const buy=page.getByRole('link',{name:'立即抢购'})
  await expect(buy).toHaveAttribute('href','/checkout/41?flash=8')
  await expect(page.getByRole('link',{name:'指定打手购买'})).toHaveCount(0)
  claimed=true;await page.reload()
  await expect(page.getByText('本账号已参加本场秒杀')).toBeVisible()
  await expect(buy).toHaveCount(0)
  await expect(page.getByRole('link',{name:'指定打手购买'})).toHaveCount(0)
})
test('balance reward waits for a server receipt and prevents repeats after an uncertain response',async({page})=>{
  await login(page)
  let receipt=false,pays=0
  await fixtureApi(page,r=>{
    const p=pathname(r)
    if(p.endsWith('/order/42'))return ok(r,{id:42,status:'CONFIRMED',productName:'打赏订单'})
    if(p.endsWith('/order/42/reward')&&r.request().method()==='POST'){
      expect(r.request().headers().authorization).toBe('Bearer user-e2e')
      expect(r.request().postDataJSON()).toMatchObject({amount:'5.00',requestId:expect.stringMatching(/^reward-[a-f0-9-]+$/)})
      pays++;return r.abort()
    }
    if(p.endsWith('/order/42/reward'))return ok(r,{eligible:!receipt,minAmount:5,maxAmount:30,balance:25,reward:receipt?{amount:5,status:'PAID'}:undefined})
    return ok(r,[])
  })
  await page.goto('/orders/42')
  await page.getByRole('button',{name:'打赏打手'}).click()
  await page.getByRole('button',{name:'确认余额打赏'}).click()
  await expect(page.getByText(/打赏结果未确认/)).toBeVisible()
  await expect(page.getByRole('button',{name:'确认余额打赏'})).toHaveCount(0)
  receipt=true
  await page.getByRole('button',{name:'刷新打赏账单'}).click()
  await expect(page.getByText(/打赏 ¥5 · 已到账/)).toBeVisible()
  expect(pays).toBe(1)
})
test('published homepage features use tenant configuration and an acknowledged bulletin does not reopen',async({page})=>{
  const recommended:string[]=[], reads:string[]=[]
  await fixtureApi(page,r=>{
    const p=pathname(r)
    reads.push(p)
    if(p==='/api/public/bootstrap'){
      expect(r.request().method()).toBe('GET');expect(r.request().headers().authorization).toBeUndefined()
      return ok(r,homeBootstrap({site:{site_name:'测试门店',notice_popup_every_visit:'false',customer_service_home_icon_visible:'false'},
        banners:[{id:1,title:'抢购横幅',imageUrl:'/file/banner.png',linkType:'product',linkValue:'14'}],products:[{id:14,name:'推荐示例'}]}))
    }
    if(p.endsWith('/system/notice/active'))return ok(r,[{id:42,popupDisplay:1,title:'营业通知',content:'<p>今日开放</p>',updatedAt:'2026-10-01'}])
    if(p.endsWith('/display/purchase-feed'))return ok(r,{enabled:true,items:[{nickname:'测**',product_name:'团队服务',productId:'14',purchasedAtMs:Date.now()}]})
    if(p.endsWith('/recommend/categories'))return ok(r,[{id:7,name:'新手专区'}])
    if(p.endsWith('/recommend')){
      const category=new URL(r.request().url()).searchParams.get('categoryId')??''
      recommended.push(category)
      expect(category).toBe('7')
      return ok(r,[{id:14,name:'新手专用服务'}])
    }
    return ok(r,[])
  })
  await page.route('**/file/banner.png',r=>r.fulfill({contentType:'image/png',body:Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII=','base64')}))
  await page.goto('/')
  const modal=page.getByRole('dialog',{name:'营业通知'})
  await expect(modal).toBeVisible()
  await expect(modal.getByText('今日开放')).toBeVisible()
  await modal.getByRole('button',{name:'关闭'}).click()
  await expect(page).toHaveTitle('测试门店')
  await expect(page.getByRole('link',{name:'抢购横幅'})).toHaveAttribute('href','/products/14')
  await expect(page.getByRole('link',{name:'测** 刚刚购买了团队服务'})).toHaveAttribute('href','/products/14')
  await expect(page.getByRole('link',{name:/推荐示例/})).toBeVisible()
  expect(reads.filter(p=>p==='/api/public/bootstrap')).toHaveLength(1)
  expect(reads.filter(p=>['/api/system/config/site','/api/system/banner/active','/api/product/category/tree','/api/product/recommend'].includes(p))).toEqual([])
  await page.getByRole('button',{name:'新手专区'}).click()
  await expect(page.getByRole('link',{name:/新手专用服务/})).toBeVisible()
  expect(recommended).toEqual(['7'])
  await page.reload()
  await expect(page.getByRole('link',{name:/平台公告/})).toBeVisible()
  await expect(modal).toHaveCount(0)
})
test('published player profile exposes reviews and media and opens only the server-authorized conversation',async({page})=>{
  await login(page)
  let opened=0
  await fixtureApi(page,r=>{
    const p=pathname(r)
    if(p.endsWith('/config/site'))return ok(r,{order_purchase_enabled:'true'})
    if(p.endsWith('/app/players/74'))return ok(r,{id:74,nickname:'测试打手',story:'擅长组队',isOnline:1,canOrder:true,albumImages:['/file/photo.png'],voiceUrl:'/file/voice.webm'})
    if(p.endsWith('/app/players/74/reviews'))return ok(r,{records:[{id:1,rating:5,content:'配合很好'}],pages:1})
    if(p.endsWith('/app/players/74/chat')){
      opened++;expect(r.request().headers().authorization).toBe('Bearer user-e2e');return ok(r,{id:7})
    }
    if(p.endsWith('/chat/session/7'))return ok(r,{id:7,targetName:'测试打手',status:'ACTIVE'})
    if(p.endsWith('/message/list'))return ok(r,{records:[],pages:1})
    return ok(r,[])
  })
  await page.goto('/players/74')
  await expect(page.getByText('擅长组队')).toBeVisible()
  await expect(page.getByLabel('打手语音介绍').locator('audio')).toHaveAttribute('src','/file/voice.webm')
  await expect(page.getByRole('heading',{name:'相册'})).toBeVisible()
  await expect(page.getByText('配合很好')).toBeVisible()
  await expect(page.getByRole('link',{name:'指定此打手购买'})).toHaveAttribute('href','/players/74?book=1')
  expect(opened).toBe(0)
  await page.getByRole('button',{name:'联系打手'}).click()
  await expect(page).toHaveURL(/\/messages\/7$/)
  expect(opened).toBe(1)
})
test('only eligible paid orders allow selecting and confirming a player',async({page})=>{
  await login(page)
  let assigned=false,writes=0
  await fixtureApi(page,r=>{
    const p=pathname(r)
    if(p.endsWith('/order/87'))return ok(r,{id:87,productName:'测试订单',status:assigned?'ASSIGNED':'PAID',playerId:assigned?22:undefined})
    if(p.endsWith('/order/available-players'))return ok(r,{players:{records:[{id:22,nickname:'可派打手',activeOrders:0,isOnline:1}],pages:1},maxConcurrent:3})
    if(p.endsWith('/order/87/designate-player')){
      writes++;expect(r.request().postDataJSON()).toEqual({playerId:'22'});assigned=true;return ok(r)
    }
    return ok(r,[])
  })
  await page.goto('/orders/87')
  await page.getByRole('button',{name:'指定打手',exact:true}).click()
  await page.getByRole('button',{name:'选择 可派打手'}).click()
  expect(writes).toBe(0)
  await page.getByRole('button',{name:'确认指派 可派打手'}).click()
  await expect(page.getByRole('link',{name:'联系打手'})).toHaveAttribute('href','/messages/by-order/87')
  await expect(page.getByRole('button',{name:'指定打手',exact:true})).toHaveCount(0)
  expect(writes).toBe(1)
})
test('a disabled tenant directory removes its tab and prevents fetching player data on legacy deep links',async({page})=>{
  let privateDirectoryReads=0
  await fixtureApi(page,r=>{
    const site={player_directory_enabled:'false'}
    if(pathname(r)==='/api/public/bootstrap')return ok(r,homeBootstrap({site}))
    if(pathname(r).endsWith('/system/config/site'))return ok(r,site)
    if(pathname(r).includes('/app/players'))privateDirectoryReads++
    return ok(r,[])
  })
  await page.goto('/#/pages/players/detail?id=64')
  await expect(page.getByText('本站暂未开放打手目录。')).toBeVisible()
  expect(privateDirectoryReads).toBe(0)
  await page.getByRole('button',{name:'返回',exact:true}).click()
  await expect(page).toHaveURL(/\/$/)
  const nav=page.getByRole('navigation',{name:'主导航'})
  await expect(nav.getByRole('link',{name:'打手',exact:true})).toHaveCount(0)
  await expect(nav.getByRole('link',{name:'分类',exact:true})).toBeVisible()
  expect(privateDirectoryReads).toBe(0)
})
test('workbench restores online status from the server and displays role-specific unread counts',async({page})=>{
  await login(page,'player');await login(page)
  let online=false,writes=0
  await fixtureApi(page,r=>{
    const p=pathname(r)
    if(p.endsWith('/player/profile'))return ok(r,{id:8,nickname:'测试接单员',status:'ACTIVE',isOnline:Number(online)})
    if(p.endsWith('/workbench/summary')){
      expect(r.request().headers().authorization).toBe('Bearer player-e2e')
      return ok(r,{systemUnread:3,chatUnread:5})
    }
    if(p.endsWith('/player/online-status')){
      writes++;expect(r.request().headers().authorization).toBe('Bearer player-e2e')
      online=new URL(r.request().url()).searchParams.get('online')==='true'
    }
    return ok(r,{})
  })
  await page.goto('/work/player')
  await expect(page.getByRole('link',{name:/系统通知.*3/})).toHaveAttribute('href','/work/player/inbox')
  await expect(page.getByRole('link',{name:/打手消息.*5/})).toBeVisible()
  await page.getByRole('button',{name:'开启接单'}).click()
  await expect(page.getByRole('button',{name:'暂停接单'})).toBeVisible()
  await page.reload()
  await expect(page.getByRole('button',{name:'暂停接单'})).toBeVisible()
  expect(writes).toBe(1)
})
test('microphone recording gives an explicit preview before any upload',async({page,context})=>{
  await login(page,'player')
  await context.grantPermissions(['microphone'])
  let uploaded=0
  await fixtureApi(page,r=>{
    const p=pathname(r)
    if(p.endsWith('/player/profile'))return ok(r,{id:19,nickname:'录音测试',status:'ACTIVE'})
    if(p.endsWith('/revisions'))return ok(r,[])
    if(p.endsWith('/profile-audio')){uploaded++;return ok(r,'/file/recording.webm')}
    return ok(r,{})
  })
  await page.goto('/work/player/homepage')
  await page.getByRole('button',{name:'开始录音'}).click()
  await expect(page.getByRole('button',{name:'结束录音'})).toBeVisible()
  await page.getByRole('button',{name:'结束录音'}).click()
  await expect(page.getByLabel('待上传语音试听')).toBeVisible()
  expect(uploaded).toBe(0)
  await page.getByRole('button',{name:'取消语音操作'}).click()
  await expect(page.getByLabel('待上传语音试听')).toHaveCount(0)
  expect(uploaded).toBe(0)
})
test('saved checkout data uses the current form fields and internal customer service opens only on request',async({page})=>{
  await login(page)
  let stopSelling=false,saved=0,contacted=0
  await fixtureApi(page,r=>{
    const p=pathname(r)
    if(p.endsWith('/config/site'))return ok(r,{order_purchase_enabled:String(!stopSelling),order_contact_purchase_enabled:String(stopSelling)})
    if(p.endsWith('/product/33'))return ok(r,{categoryId:6})
    if(p.endsWith('/form-fields'))return ok(r,[{id:7,fieldLabel:'游戏编号',fieldType:'TEXT',required:1}])
    if(p.endsWith('/game-info/list/6'))return ok(r,[{id:3,label:'测试资料',savedFields:{游戏编号:'game-23',废弃字段:'不得保存'}}])
    if(p.endsWith('/game-info/dynamic')){
      saved++;expect(r.request().headers().authorization).toBe('Bearer user-e2e')
      expect(r.request().postDataJSON()).toEqual({categoryId:'6',label:'常用账号',savedFields:{游戏编号:'game-23'}})
      return ok(r)
    }
    if(p.endsWith('/order/quote'))return ok(r,{productId:33,productName:'报价测试',amount:20})
    if(p.endsWith('/chat/session/cs')){
      contacted++;expect(r.request().method()).toBe('POST')
      expect(new URL(r.request().url()).searchParams.get('productId')).toBe('33');return ok(r,{id:19})
    }
    if(p.endsWith('/chat/session/19'))return ok(r,{id:19,targetName:'测试客服',status:'ACTIVE'})
    if(p.endsWith('/message/list'))return ok(r,{records:[],pages:1})
    return ok(r,[])
  })
  await page.goto('/checkout/33')
  await page.getByLabel('已保存资料').selectOption({label:'测试资料'})
  await expect(page.getByLabel('游戏编号（必填）')).toHaveValue('game-23')
  expect(saved).toBe(0)
  await page.getByLabel('资料名称（可选）').fill('常用账号')
  await page.getByRole('button',{name:'保存下单资料'}).click()
  await expect(page.getByText('资料已保存')).toBeVisible()
  expect(saved).toBe(1)
  stopSelling=true;await page.reload()
  await expect(page.getByRole('heading',{name:'仅联系客服购买'})).toBeVisible()
  expect(contacted).toBe(0)
  await page.getByRole('button',{name:'联系客服',exact:true}).click()
  await expect(page).toHaveURL(/\/messages\/19$/)
  expect(contacted).toBe(1)
})
test('theme selection persists only while tenant allows it and defaults to tenant policy',async({page})=>{
  let canSwitch=true
  await page.route('**/api/system/config/theme',r=>ok(r,{id:'neumorphism',userSwitchEnabled:String(canSwitch),userThemeOptions:'default,dark'}))
  await page.goto('/account/services')
  const html=page.locator('html')
  await expect(html).toHaveAttribute('data-theme','neumorphism')
  await page.getByRole('radio',{name:'深色'}).click()
  await expect(html).toHaveAttribute('data-theme','dark')
  await page.reload()
  await expect(html).toHaveAttribute('data-theme','dark')
  canSwitch=false
  await page.reload()
  await expect(html).toHaveAttribute('data-theme','neumorphism')
  await expect(page.getByRole('radiogroup',{name:'显示主题'})).toHaveCount(0)
})
