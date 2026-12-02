import { expect,type Page,type TestInfo } from '@playwright/test'
import { mkdir,readFile } from 'node:fs/promises'
import { dirname,join } from 'node:path'
import { fixtureApi,test } from './apiFixture'

const order={id:21,orderNo:'QA-21',productName:'双人陪练场',status:'IN_PROGRESS',playerId:7,amount:'60.00',settleAmount:42}
const pay={paymentId:50,paymentNo:'QA-D50',amount:60,eligible:true}
const record={id:71,amount:15,status:'COMPLETED',createdAt:'2026-07-01',accountTypeSnapshot:'BANK',accountNoSnapshot:'test-account-0217'}
const policy={requiredAmount:100,paidAmount:100,outstandingAmount:0,needsPayment:false}
const rows=(...records:unknown[])=>({records,pages:1})
type Role='user'|'player'
type Mode=Role|'both'|'matrix'|'anonymous'
type Data=Record<string,unknown>
async function prepare(page:Page,mode:Mode='matrix',custom:Data={}){
  await page.addInitScript(mode=>{
    const active=mode==='matrix'?(location.pathname.endsWith('/apply')?'user':location.pathname==='/work/staff'?'anonymous':'player'):mode
    for(const r of ['user','player']){
      const k='delta-h5:session:'+location.host+':'+r
      if(active==='both'||active===r)localStorage.setItem(k,'deep-fixture-'+r)
      else localStorage.removeItem(k)
    }
  },mode)
  const failures:string[]=[],calls:{path:string;role:string;filter:string|null}[]=[]
  page.on('pageerror',e=>failures.push(e.message))
  const taskPush=new Map<string,()=>void>()
  await page.routeWebSocket('**/ws/chat',ws=>ws.onMessage(raw=>{
    const packet=JSON.parse(String(raw))
    if(packet.type==='ping'){ws.send('{"type":"pong"}');return}
    if(packet.type!=='auth')return
    taskPush.set(String(packet.chatRole).toLowerCase(),()=>ws.send('{"type":"workbench_changed"}'))
    ws.send('{"type":"auth","success":true}')
  }))
  const data:Data={
    '/system/config/site':{},'/workbench/summary':{},'/product/category/tree':[{id:2,name:'进阶训练'}],
    '/player/apply/status':{registered:true,status:'PENDING'},'/user/auth/wechat/security':{phoneBound:true},
    '/player/profile':{id:7,nickname:'舟舟',levelName:'精英',status:'ACTIVE',isOnline:1},
    '/player/homepage/revisions':[{id:'9',status:'PENDING_REVIEW',review_note:'资料审核样例'}],
    '/player/home':{wallet:{totalIncome:142,balance:85},todayIncome:42,todayCompleted:1},
    '/player/work/my':rows(order),'/player/order/hall':rows({...order,status:'PAID',commissionRate:.3}),
    '/player/work/21':order,'/player/order/21/progress':[{id:43,content:'第一回合完成'}],
    '/player/order/teammate/available':{players:rows({id:9,nickname:'远山',levelName:'精英',activeOrders:1}),requiredLevelName:'精英'},
    '/player/earnings/summary':{totalIncome:142,balance:85,frozenAmount:20,pendingIncome:15},
    '/player/earnings/detail':rows({id:23,type:'INCOME',amount:42,remark:'陪练服务收益'}),
    '/player/earnings/pending':[{orderId:25,productName:'待结算样例',amount:15}],
    '/player/withdraw/deposit-status':policy,'/player/withdraw':rows(record),'/player/withdraw/71':record,
    '/player/deposit/refund/context':{...policy,payments:[pay,{...pay,paymentId:51,paymentNo:'QA-D51'}],history:[]},
    '/player/account':[{id:3,type:'BANK',accountName:'样例',accountNo:'test-account-0217',isDefault:1}],
    ...custom,
  }
  await fixtureApi(page,async r=>{
    const req=r.request(),url=new URL(req.url()),path=url.pathname.replace(/^\/api/,'')
    const auth=req.headers().authorization
    const role=auth==='Bearer deep-fixture-player'?'player':auth==='Bearer deep-fixture-user'?'user':auth?'unexpected':'public'
    calls.push({path,role,filter:url.searchParams.get('filter')})
    let expected:Role|'public'|undefined
    if(path==='/player/apply/status'||path.startsWith('/user/'))expected='user'
    else if(path.startsWith('/player/'))expected='player'
    else if(path==='/workbench/tasks')expected=new URL(page.url()).searchParams.get('role')==='player'?'player':'user'
    else if(path!=='/workbench/summary')expected='public'
    if((expected&&expected!==role)||req.method()!=='GET'){failures.push(req.method()+' '+path+' role='+role);return r.abort()}
    let value=data[path]
    if(path==='/workbench/tasks')value={tasks:[{title:role==='player'?'待处理训练邀请':'待支付训练单',kind:role==='player'?'INVITE':'PAY',id:'21',version:'1',urgent:true,unread:true}],hasMore:false}
    if(path==='/player/order/invite-list')value=url.searchParams.get('type')==='sent'?[{id:3,orderId:21,toNickname:'远山',status:'INVITED'}]:
      [{id:2,orderId:21,fromNickname:'训练队长',status:'INVITED',splitType:'CUSTOM',splitAmount:18}]
    if(value===undefined){failures.push('unmapped '+path);return r.abort()}
    return r.fulfill({json:{code:200,data:value}})
  })
  return {failures,calls,taskPush}
}
async function capture(page:Page,info:TestInfo,name:string){
  const path=process.env.DELTA_WORKFORCE_SHOTS?join(process.env.DELTA_WORKFORCE_SHOTS,name+'.png'):info.outputPath(name+'.png')
  await mkdir(dirname(path),{recursive:true})
  await page.screenshot({path,animations:'disabled'})
}
// Keep this matrix independent of the router implementation: a new workforce registration fails until it has a body assertion.
const routes=[
  ['staff','/work/staff','未配置有效的工作人员后台地址'],
  ['work-tasks','/work/tasks?role=player','待处理训练邀请'],
  ['player-home','/work/player','舟舟'],['player-apply','/work/player/apply','申请审核中'],
  ['player-homepage','/work/player/homepage','资料审核样例'],
  ['player-hall','/work/player/hall','立即接单'],['player-orders','/work/player/orders','双人陪练场'],
  ['player-order','/work/player/orders/21','提交完单'],['player-progress','/work/player/orders/21/progress','第一回合完成'],
  ['team-candidates','/work/player/orders/21/invite','远山'],['player-invites','/work/player/invites','训练队长'],
  ['player-withdraw','/work/player/withdraw','申请提现'],['player-withdraw-list','/work/player/withdraw/history','2026-07-01'],
  ['player-withdraw-detail','/work/player/withdraw/history/71','尾号 0217'],
  ['player-deposit-refund','/work/player/deposit/refund','QA-D50'],['player-earnings','/work/player/earnings','待结算样例'],
  ['player-earnings-detail','/work/player/earnings/detail','陪练服务收益'],
  ['player-accounts','/work/player/accounts','尾号 0217'],['player-account-edit','/work/player/accounts/edit','保存账户'],
] as const

for(const width of [320,390])test(`19 个工作域真实视图 · ${width}px`,async({page},info)=>{
  test.setTimeout(90000)
  const source=await readFile(new URL('../src/app/routes.ts',import.meta.url),'utf8')
  const registered=[...source.matchAll(/name:\s*'([^']+)',\s*component:\s*\(\)\s*=>\s*import\('\.\.\/features\/workforce\//g)].map(m=>m[1])
  expect(registered.sort()).toEqual(routes.map(r=>r[0]).sort())
  await page.setViewportSize({width,height:width===320?720:844})
  const {failures}=await prepare(page)
  for(const [name,path,body] of routes)await test.step(name,async()=>{
    await page.goto(path)
    const main=page.getByRole('main')
    await expect(main.getByText(body,{exact:false}).first()).toBeVisible()
    await expect(main.getByRole('alert')).toHaveCount(0)
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width+1)
    await capture(page,info,width+'-'+name)
    expect(failures).toEqual([])
  })
})

test('工作台先处理订单再管理，停用账号没有接单开关',async({page})=>{
  const {failures}=await prepare(page,'player',{'/player/profile':{id:7,nickname:'休整中',status:'SUSPENDED',isOnline:1}})
  await page.goto('/work/player')
  const duty=page.getByRole('region',{name:'打手身份与接单状态'})
  await expect(duty).toContainText('当前账号不可接单')
  await expect(duty.getByRole('button')).toHaveCount(0)
  const recent=page.getByRole('region',{name:'待处理订单'}),menu=page.getByRole('navigation',{name:'工作与管理'})
  await expect(recent.getByRole('link',{name:order.productName})).toBeVisible()
  expect((await recent.boundingBox())!.y).toBeLessThan((await menu.boundingBox())!.y)
  await recent.getByRole('link',{name:order.productName}).click()
  await expect(page).toHaveURL(/\/orders\/21$/)
  expect(failures).toEqual([])
})

test('邀请在独立确认框中指明订单与金额，Esc 返回发起按钮，切方向无写入',async({page},info)=>{
  const {failures}=await prepare(page,'player')
  await page.emulateMedia({reducedMotion:'reduce'})
  await page.route('**/api/system/config/theme',r=>{
    expect(r.request().headers().authorization).toBeUndefined()
    return r.fulfill({json:{code:200,data:{id:'dark',userSwitchEnabled:'false'}}})
  })
  await page.goto('/work/player/invites')
  const action=page.getByRole('button',{name:'拒绝邀请'})
  await action.click()
  const decision=page.getByRole('dialog',{name:'拒绝邀请？'})
  await expect(page.locator('html')).toHaveAttribute('data-theme','dark')
  await expect(decision).toHaveCSS('animation-name','none')
  await expect(decision.getByText(/训练队长.*订单：21/)).toBeVisible()
  await expect(decision.getByText('队友分成：¥18.00')).toBeVisible()
  await expect(decision.getByRole('button',{name:'取消'})).toBeFocused()
  await capture(page,info,'invite-decision')
  await page.keyboard.press('Escape')
  await expect(decision).toHaveCount(0);await expect(action).toBeFocused()
  await page.getByRole('button',{name:'发出的'}).click()
  await expect(page.getByText('远山')).toBeVisible()
  await expect(action).toHaveCount(0);expect(failures).toEqual([])
})

test('接单详情：同一确认层核对订单与队友，取消不写入，移除只提交所选成员',async({page},info)=>{
  await page.setViewportSize({width:320,height:568})
  const member={id:31,playerId:12,nickname:'测试协同队友',status:'ACCEPTED'}
  const {failures}=await prepare(page,'player',{'/player/work/21':{...order,teammates:[member]}})
  const writes:unknown[]=[]
  await page.route('**/api/player/order/21/teammates/31/remove',async r=>{
    expect(r.request().method()).toBe('POST')
    expect(r.request().headers().authorization).toBe('Bearer deep-fixture-player')
    writes.push(r.request().postDataJSON());await r.fulfill({json:{code:200,data:null}})
  })
  await page.goto('/work/player/orders/21')
  const remove=page.getByRole('button',{name:'移除队友',exact:true})
  await remove.click()
  const dialog=page.getByRole('dialog',{name:'移除队友？'})
  await expect(dialog).toBeVisible()
  await expect(dialog.getByText(/QA-21.*测试协同队友/)).toBeVisible()
  await expect(dialog.getByRole('button',{name:'取消'})).toBeFocused()
  await expect(dialog.getByRole('button',{name:'确认移除'})).toBeDisabled()
  await dialog.getByLabel('移除原因').fill('本地验收取消');await page.keyboard.press('Escape')
  await expect(dialog).toHaveCount(0);await expect(remove).toBeFocused();expect(writes).toEqual([])
  await remove.click();await dialog.getByLabel('移除原因').fill('本地验收更换班次')
  await capture(page,info,'work-order-remove-320')
  await dialog.getByRole('button',{name:'确认移除'}).click()
  await expect(dialog).toHaveCount(0);expect(writes).toEqual([{reason:'本地验收更换班次'}]);expect(failures).toEqual([])
})
test('完单凭证与拒绝指派保留原校验、草稿和快捷原因，操作只在当前订单生效',async({page})=>{
  await page.setViewportSize({width:390,height:680})
  const {failures}=await prepare(page,'player')
  await page.goto('/work/player/orders/21')
  const finish=page.getByRole('button',{name:'提交完单',exact:true});await finish.click()
  const panel=page.getByRole('dialog',{name:'提交完单？'});await expect(panel).toBeVisible()
  await expect(panel.getByText(/QA-21/)).toBeVisible()
  await expect(panel.locator('input[type=file]')).toHaveAttribute('accept','image/jpeg,image/png,image/webp')
  await expect(panel.getByRole('button',{name:'确认提交完单'})).toBeDisabled()
  await panel.getByRole('button',{name:'取消'}).click();await expect(finish).toBeFocused()
  await page.route('**/api/player/work/21',r=>r.fulfill({json:{code:200,data:{...order,status:'ASSIGNED'}}}))
  await page.reload()
  const reject=page.getByRole('button',{name:'拒绝指派',exact:true});await reject.click()
  const decision=page.getByRole('dialog',{name:'拒绝指派？'})
  await expect(decision.getByRole('button',{name:'确认拒绝指派'})).toBeDisabled()
  await decision.getByRole('button',{name:'时间冲突'}).click()
  await expect(decision.getByLabel('拒绝原因')).toHaveValue('时间冲突')
  await page.keyboard.press('Escape');await expect(reject).toBeFocused();await reject.click()
  await expect(decision.getByLabel('拒绝原因')).toHaveValue('时间冲突')
  await decision.getByRole('button',{name:'取消'}).click();expect(failures).toEqual([])
})

test('完单凭证提交失败可核对后重试；锁住重复点击，不重传图片',async({page})=>{
  const {failures}=await prepare(page,'player')
  const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII=','base64')
  const url='/file/work-order-proof.png'
  let uploaded=0,attempt=0
  await page.route('**/api/common/file/upload',r=>{
    expect(r.request().method()).toBe('POST');expect(r.request().headers().authorization).toBe('Bearer deep-fixture-player')
    expect(r.request().headers()['content-type']).toContain('multipart/form-data');uploaded++
    return r.fulfill({json:{code:200,data:url}})
  })
  await page.route('**'+url,r=>r.fulfill({contentType:'image/png',body:png}))
  let release!:()=>void
  const hold=new Promise<void>(resolve=>release=resolve)
  await page.route('**/api/player/order/21/complete',async r=>{
    expect(r.request().method()).toBe('POST');expect(r.request().headers().authorization).toBe('Bearer deep-fixture-player')
    expect(r.request().postDataJSON()).toEqual({images:url})
    if(++attempt===1){await hold;return r.fulfill({json:{code:409,msg:'请核对凭证后重试'}})}
    return r.fulfill({json:{code:200,data:null}})
  })
  await page.goto('/work/player/orders/21')
  await page.getByRole('button',{name:'提交完单',exact:true}).click()
  const panel=page.getByRole('dialog',{name:'提交完单？'}),ok=panel.getByRole('button',{name:'确认提交完单'})
  await panel.locator('input[type=file]').setInputFiles({name:'proof.png',mimeType:'image/png',buffer:png})
  await ok.click();await expect.poll(()=>attempt).toBe(1)
  try{await expect(ok).toBeDisabled();await ok.dispatchEvent('click');await page.keyboard.press('Escape');await expect(panel).toBeVisible()}finally{release()}
  await expect(panel.getByRole('alert')).toHaveText('请核对凭证后重试')
  await expect(panel.getByRole('button',{name:'移除完单凭证 1'})).toBeVisible()
  await ok.click();await expect(panel).toHaveCount(0)
  expect([uploaded,attempt]).toEqual([1,2]);expect(failures).toEqual([])
})
test('移除回执不明但读回时队友已退出，旧确认不能再提交',async({page})=>{
  const {failures}=await prepare(page,'player')
  let writes=0,afterReads=0
  const member={id:31,playerId:12,nickname:'测试协同队友',status:'ACCEPTED'}
  await page.route('**/api/player/work/21',r=>{
    if(writes)afterReads++
    return r.fulfill({json:{code:200,data:{...order,teammates:writes?[]:[member]}}})
  })
  await page.route('**/api/player/order/21/teammates/31/remove',r=>{writes++;return r.abort('failed')})
  await page.goto('/work/player/orders/21')
  await page.getByRole('button',{name:'移除队友',exact:true}).click()
  const panel=page.getByRole('dialog',{name:'移除队友？'})
  await panel.getByLabel('移除原因').fill('排期已更改')
  await panel.getByRole('button',{name:'确认移除'}).click()
  await expect.poll(()=>afterReads).toBe(1)
  await expect(panel).toHaveCount(0);await expect(page.getByRole('button',{name:'移除队友',exact:true})).toHaveCount(0)
  expect(writes).toBe(1);expect(failures).toEqual([])
})

test('已缴可展开押金明细，账户为空可直达新增而不提交',async({page})=>{
  const {failures}=await prepare(page,'player',{'/player/account':[]})
  await page.goto('/work/player/withdraw')
  await expect(page.getByRole('heading',{name:'可提现 ¥85.00'})).toBeVisible()
  const policyTip=page.locator('details').filter({hasText:'押金状态'})
  await expect(policyTip).not.toHaveAttribute('open','')
  await expect(page.getByRole('button',{name:'申请提现'})).toBeDisabled()
  await policyTip.locator('summary').click()
  await expect(policyTip.getByText(/已缴 ¥100/)).toBeVisible()
  await page.getByRole('link',{name:'添加收款账户'}).click()
  await expect(page.getByLabel('收款方式')).toBeVisible()
  expect(failures).toEqual([])
})

test('待补缴时押金操作默认展开，不出现提现输入框',async({page},info)=>{
  const {failures}=await prepare(page,'player',{'/player/withdraw/deposit-status':{...policy,paidAmount:70,outstandingAmount:30,needsPayment:true}})
  await page.goto('/work/player/withdraw')
  await expect(page.getByText('还需补缴 ¥30')).toBeVisible()
  await expect(page.getByRole('button',{name:'微信补缴押金'})).toBeEnabled()
  await expect(page.getByLabel('提现金额')).toHaveCount(0)
  await capture(page,info,'withdraw-due');expect(failures).toEqual([])
})

test('退款草稿紧邻选中的支付单，切单不带旧原因，键盘取消返回原处',async({page},info)=>{
  const {failures}=await prepare(page,'player')
  await page.goto('/work/player/deposit/refund')
  const row=(id:string)=>page.locator('article').filter({hasText:id})
  await row('QA-D50').getByRole('button',{name:'申请原路退款'}).click()
  await row('QA-D50').getByLabel('退款原因').fill('这是一条测试草稿')
  const source=row('QA-D51').getByRole('button',{name:'申请原路退款'})
  await source.click()
  const form=row('QA-D51').getByRole('form',{name:'申请退回支付单 QA-D51'})
  await expect(form.getByLabel('退款原因')).toBeFocused()
  await expect(form.getByLabel('退款原因')).toHaveValue('')
  await expect(form.getByRole('button',{name:'提交退款申请'})).toBeDisabled()
  await expect(row('QA-D50').getByRole('textbox')).toHaveCount(0)
  await capture(page,info,'refund-selected')
  await form.getByRole('button',{name:'取消'}).press('Enter')
  await expect(source).toBeFocused();expect(failures).toEqual([])
})

test('同机双身份切换待办清除筛选，动作指向当前角色；读请求凭据不混用',async({page})=>{
  const {failures,calls,taskPush}=await prepare(page,'both')
  await page.goto('/work/tasks?role=player')
  await expect(page.getByRole('heading',{name:'打手待办'})).toBeVisible()
  await page.getByLabel('筛选').selectOption('URGENT')
  await expect(page.getByRole('link',{name:'去处理'})).toHaveAttribute('href','/work/player/invites')
  await expect.poll(()=>taskPush.has('player')).toBe(true)
  // Observe a whole debounce window: an authenticated handshake is not itself a task update.
  await page.evaluate(()=>new Promise<void>(done=>setTimeout(done,420)))
  expect(calls.filter(c=>c.path==='/workbench/tasks').map(c=>[c.role,c.filter])).toEqual([['player','ALL'],['player','URGENT']])
  taskPush.get('player')!()
  await expect.poll(()=>calls.filter(c=>c.path==='/workbench/tasks').length).toBe(3)
  await page.getByRole('link',{name:'查看客户待办'}).click()
  await expect(page.getByRole('heading',{name:'客户待办'})).toBeVisible()
  await expect(page.getByLabel('筛选')).toHaveValue('ALL')
  await expect(page.getByRole('link',{name:'去处理'})).toHaveAttribute('href','/orders/21/pay')
  await expect(page.getByText('待处理训练邀请')).toHaveCount(0)
  expect(calls.filter(c=>c.path==='/workbench/tasks').map(c=>[c.role,c.filter])).toEqual([['player','ALL'],['player','URGENT'],['player','URGENT'],['user','ALL']]);expect(failures).toEqual([])
})

test('协同队员只读服务进度；不可完单、填进度或管理队友',async({page})=>{
  const {failures}=await prepare(page,'player',{'/player/work/21':{...order,playerId:99,teammates:[{id:18,playerId:7,status:'ACCEPTED'}]}})
  await page.goto('/work/player/orders/21/progress')
  await expect(page.getByText('第一回合完成')).toBeVisible()
  await expect(page.getByLabel('进度说明')).toHaveCount(0)
  await page.getByRole('link',{name:'查看接单详情'}).click()
  await expect(page.getByRole('button',{name:'申请替换自己'})).toBeVisible()
  await expect(page.getByRole('button',{name:/提交完单|替换全队/})).toHaveCount(0)
  await expect(page.getByRole('link',{name:'联系下单用户'})).toHaveCount(0)
  expect(failures).toEqual([])
})

test('客户单身份深链不读取打手数据，不能由待办切到缺失的角色',async({page})=>{
  test.setTimeout(60000)
  const {failures,calls}=await prepare(page,'user')
  for(const [name,path] of routes.filter(([n])=>!['staff','player-apply','player-home','work-tasks'].includes(n))){
    await test.step(name,async()=>{
      await page.goto(path)
      await expect(page.getByRole('main').getByRole('link',{name:'进入打手工作台'})).toHaveAttribute('href','/work/player')
    })
  }
  await page.goto('/work/tasks?role=player')
  await expect(page.getByRole('link',{name:'登录后查看待办'})).toHaveAttribute('href','/work/player')
  await page.goto('/work/tasks')
  await expect(page.getByText('待支付训练单')).toBeVisible()
  await expect(page.getByRole('link',{name:'查看打手待办'})).toHaveCount(0)
  expect(calls.filter(c=>c.path.startsWith('/player/'))).toEqual([]);expect(failures).toEqual([])
})

test('备选队员就地展开分成；收款账户的移除可以取消，列表不披露完整账号',async({page})=>{
  const {failures}=await prepare(page,'player')
  await page.goto('/work/player/orders/21/invite')
  const candidate=page.locator('article').filter({has:page.getByRole('button',{name:/远山/})})
  await candidate.getByRole('button',{name:/远山/}).click()
  await candidate.getByLabel('分成方式').selectOption('CUSTOM')
  await candidate.getByLabel('队友金额').fill('18')
  await candidate.getByRole('button',{name:'取消'}).click()
  await expect(candidate.getByLabel('队友金额')).toHaveCount(0)
  await page.goto('/work/player/accounts')
  const account=page.locator('article').filter({hasText:'尾号 0217'})
  await expect(account.getByText('默认',{exact:true})).toBeVisible()
  await expect(page.getByRole('main')).not.toContainText('test-account-0217')
  await account.getByRole('button',{name:'移除',exact:true}).click()
  await account.getByRole('button',{name:'保留账户'}).click()
  await expect(account.getByRole('button',{name:'确认移除'})).toHaveCount(0)
  expect(failures).toEqual([])
})

test('匿名不能申请或进入打手台；只有打手身份不能代客户申请入驻',async({page})=>{
  const {failures,calls}=await prepare(page,'anonymous')
  await page.goto('/work/player')
  await expect(page.getByRole('link',{name:'登录后进入'})).toHaveAttribute('href',/login\?redirect=/)
  await page.goto('/work/player/apply')
  await expect(page.getByRole('link',{name:'登录后申请入驻'})).toBeVisible()
  expect(calls.filter(c=>c.role!=='public')).toEqual([]);expect(failures).toEqual([])
})

test('打手单身份进入入驻深链仍须客户身份，不请求客户申请进度',async({page})=>{
  const {failures,calls}=await prepare(page,'player')
  await page.goto('/work/player/apply')
  await expect(page.getByRole('link',{name:'登录后申请入驻'})).toBeVisible()
  expect(calls.some(c=>c.path==='/player/apply/status'||c.role==='user')).toBe(false)
  expect(failures).toEqual([])
})
