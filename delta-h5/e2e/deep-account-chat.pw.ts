import { expect, test, type Page, type Locator } from '@playwright/test'
import { mkdir } from 'node:fs/promises'
import { join } from 'node:path'
import type { Conversation, Message } from '../src/features/chat/api'
import type { Transaction, RechargePackage } from '../src/features/wallet/api'
import type { Policy, BindingStatus, SecurityStatus } from '../src/features/account/api'
import type { IdentityStatus } from '../src/features/account/identity'

type Actor = 'anonymous' | 'user' | 'player'
import {captcha} from './fixtures/captcha'
async function isolate(page: Page, origin: string, actor: Actor, mode: 'default' | 'quiet' | 'denied' = 'default') {
  const errors: string[] = [], requests: string[] = []
  const targetType = actor === 'player' ? 'USER' : 'PLAYER'
  const room: Conversation = { id: 17, targetType, targetName: '排期协作', unreadCount: mode==='quiet'?0:2, lastMessage: '请确认周六排期', status: 'ACTIVE' }
  const rooms: Conversation[] = [room, { id: 18, targetName: '历史会话', unreadCount: 0, lastMessage: '已收到', status: 'CLOSED' }]
  const messages: Message[] = [
    { id: 2, type: 'TEXT', senderType: actor.toUpperCase(), content: '可以，按原计划进行。', createdAt: '2026-01-08 09:20' },
    { id: 1, type: 'TEXT', senderType: targetType, content: '请确认周六排期', createdAt: '2026-01-08 09:17' }
  ]
  const ledger: Transaction[] = [{ id: 11, type: 'REFUND', amount: '12.20', remark: '订单退款', createdAt: '2026-01-08 09:20' },
    { id: 12, type: 'BALANCE_PAY', amount: '-20.00', remark: '订单支付', createdAt: '2026-01-08 08:00' }]
  const publicReads: Record<string, unknown> = {
    '/system/config/site': { age_confirmation_enabled: 'false' }, '/system/config/theme': { id: 'default', userSwitchEnabled: 'false' },
    '/system/notice/active': [{ id: 3, title: '排期公告', createdAt: '2026-01-08', content: '<p>周六正常接单</p>' }],
    '/user/auth/login-policy': { primaryMethod: 'PHONE', phoneEnabled: true, passwordEnabled: true, available: true } satisfies Policy,
    '/user/auth/captcha': { captchaId: 'isolated', image: captcha },
    '/system/recharge-packages': [{ id: 'half', name: '基础套餐', amount: '50', bonus: '5' }, { id: 'full', name: '进阶套餐', amount: '100', bonus: '12' }] satisfies RechargePackage[],
    '/app/display/spend-ranking': { enabled: true, items: [{ nickname: '测**', spend: '16.80' }] },
    ...Object.fromEntries(['user_agreement','privacy_policy','about_us'].map(key => ['/system/content/key/'+key, {configValue: '<p>本地正文 '+key+'</p>'}]))
  }
  const both: Record<string, unknown> = {
    '/workbench/summary': {systemUnread:1,chatUnread:2}, '/common/chat/session/list':rooms, '/common/chat/session/17':room,
    '/common/chat/session/by-order/43':room, '/common/chat/message/list': {records:messages,pages:1},
    '/message/list':{records:[{id:8,title:'排期已确认',content:'请查收本次排期。',isRead:0,createdAt:'2026-01-08'}],pages:1},
    '/common/wechat/binding': {licensed:true,enabled:true,bound:true,templateReady:true} satisfies BindingStatus
  }
  const user: Record<string, unknown> = {
    '/player/apply/status':{registered:false}, '/user/profile':{id:72,nickname:'本地用户'}, '/user/wallet':{balance:'89.62'}, '/pay/transactions':{records:ledger,pages:1},
    '/user/coupons/available':[{id:8,name:'排期券',type:'FIXED',coupon_value:6,min_spend:30,valid_days:14,per_user_limit:2}],
    '/user/coupons/mine':[{id:9,name:'周末券',status:'AVAILABLE'}], '/user/membership':{enabled:true,tier:{name:'白银会员',minSpend:0,discountRate:0.95},netSpend:75,nextTier:{name:'金牌会员'},nextThreshold:100},
    '/user/invites':{code:'ABCDE234',rewardTotal:6,invitedCount:1}, '/user/identity/status':{available:true,status:'PENDING',reviewNote:'材料待审核'} satisfies IdentityStatus,
    '/user/privacy/requests':[], '/user/privacy/closure-check':{eligible:true,blockers:[],hasIdentity:true,hasPendingRequest:false}, '/user/favorites':{records:[{id:3,name:'排期服务',status:1,price:21}],pages:1},
    '/user/auth/wechat/security':{phoneBound:true,phone:'测试号码',wechatBound:false,wechatAvailable:false,passwordLoginEnabled:true,passwordSet:true} satisfies SecurityStatus
  }
  await page.addInitScript(({actor,origin}) => {
    if(location.origin===origin && actor!=='anonymous')localStorage.setItem('delta-h5:session:'+location.host+':'+actor, 'deep-fixture-'+actor)
  },{actor,origin})
  page.on('pageerror',e=>errors.push(e.message))
  page.on('response',r=>{if(r.status()>=400)errors.push(r.status()+' '+new URL(r.url()).pathname)})
  await page.context().routeWebSocket('**/*',ws=>{
    const u=new URL(ws.url());if(u.host!==new URL(origin).host||u.pathname!=='/ws/chat')errors.push('unexpected socket')
  })
  await page.context().route('**/*',async r=>{
    const req=r.request(),u=new URL(req.url())
    if(u.origin!==origin){errors.push('external '+u.host);return r.abort()}
    if(!u.pathname.startsWith('/api/'))return r.continue()
    const path=u.pathname.slice(4);requests.push(path)
    const pub=Object.hasOwn(publicReads,path)
    const data=pub?publicReads[path]:actor==='anonymous'?undefined:both[path]??(actor==='user'?user[path]:undefined)
    if(req.method()!=='GET'||data===undefined||req.headers().authorization!==(pub?undefined:'Bearer deep-fixture-'+actor)
      ||(path.startsWith('/common/chat/') && u.searchParams.get('chatRole')!==actor.toUpperCase())
      ||(path==='/common/chat/message/list' && u.searchParams.get('sessionId')!=='17')){
      errors.push(req.method()+' '+path);return r.fulfill({json:{code:400,msg:'未声明的测试读取'}})
    }
    if(mode==='denied' && path==='/common/chat/session/17')return r.fulfill({json:{code:403,msg:'无权读取此会话'}})
    return r.fulfill({json:{code:200,data}})
  })
  return {requests,errors}
}
async function capture(page:Page, name:string) {
  const width=page.viewportSize()!.width
  await page.waitForFunction(() => Array.from(document.querySelectorAll('img')).every(img => {
    const rect=img.getBoundingClientRect()
    return !rect.width || rect.bottom<=0 || rect.top>=innerHeight || img.complete
  }))
  expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width+1)
  await expect(page.getByRole('alert')).toHaveCount(0)
  if(process.env.DELTA_VISUAL_DIR){
    await mkdir(process.env.DELTA_VISUAL_DIR,{recursive:true})
    await page.screenshot({path:join(process.env.DELTA_VISUAL_DIR,width+'-'+name+'.png'), animations:'disabled', scale:'css'})
  }
}
async function alongside(left:Locator,right:Locator) {
  const [a,b]=await Promise.all([left.boundingBox(),right.boundingBox()])
  expect(a).not.toBeNull();expect(b).not.toBeNull()
  expect(b!.x).toBeGreaterThanOrEqual(a!.x+a!.width-1)
  expect(Math.min(a!.y+a!.height,b!.y+b!.height)-Math.max(a!.y,b!.y)).toBeGreaterThan(10)
}

type Sample = readonly [path:string, marker:string, actor?:Actor]
const groups: Sample[][]=[
  [['/account','本地用户'],['/account/services','权益与资产'],['/account/profile','保存资料'],['/account/security','修改密码'],['/account/privacy','暂无申请'],['/account/identity','材料待审核']],
  [['/account/coupons','排期券'],['/account/membership','白银会员'],['/account/invites','ABCDE234'],['/account/library','排期服务'],['/display','本月净消费 ¥16.80','anonymous'],['/account/wechat-notifications','已绑定']],
  [['/login','手机号登录','anonymous'],['/login/bind-phone','绑定已过期','anonymous'],...(['terms','privacy','about'] as const).map((key,i):Sample=>['/legal/'+key,'本地正文 '+['user_agreement','privacy_policy','about_us'][i],'anonymous']),['/wallet','订单退款'],['/wallet/recharge','进阶套餐']],
  ...(['user','player'] as const).map(actor=>{const p=actor==='user'?'':'/work/player';return [
    [p+'/messages','历史会话',actor],[p+'/messages/17','可以，按原计划进行。',actor],[p+'/messages/by-order/43','可以，按原计划进行。',actor],
    [p+'/inbox','排期已确认',actor]] as Sample[]})
]
for(const width of [320,390]){
  test.describe(width+'px',()=>{
    test.use({viewport:{width,height:844}})
    for (const group of groups) test('逐页核对 '+group.map(s=>s[0]).join(' '),async({browser,baseURL})=>{
      test.setTimeout(90000)
      for(const [path,marker,actor='user'] of group)await test.step(path+' '+actor,async()=>{
        // One context per route: no SPA state or credential can bleed into another observation.
        const ctx=await browser.newContext({baseURL,viewport:{width,height:844},deviceScaleFactor:1,isMobile:true,hasTouch:true,serviceWorkers:'block'})
        try{
          const page=await ctx.newPage(), {errors}=await isolate(page,baseURL!,actor)
          await page.goto(path)
          await expect(page.locator('#content').getByText(marker,{exact:false}).first(),path+' '+errors.join(',')).toBeVisible()
          await capture(page,actor+'-'+path.substring(1).replaceAll('/','-'))
          expect(errors).toEqual([])
        }finally{await ctx.close()}
      })
    })
    for(const actor of ['user','player'] as const)test(actor+' 未读筛选、会话输入和附件权限',async({page,baseURL})=>{
      const {errors,requests}=await isolate(page,baseURL!,actor)
      await page.goto((actor==='user'?'':'/work/player')+'/messages')
      const read=page.getByRole('link',{name:/历史会话/});await expect(read).toBeVisible()
      const n=requests.filter(p=>p==='/common/chat/session/list').length,filter=page.getByRole('button',{name:'只看未读'})
      await filter.focus();await filter.press('Space')
      await expect(filter).toHaveAttribute('aria-pressed','true');await expect(read).toHaveCount(0)
      expect(requests.filter(p=>p==='/common/chat/session/list')).toHaveLength(n)
      await capture(page,actor+'-messages-unread')
      await page.getByRole('link',{name:/排期协作/}).click()
      const draft=page.getByRole('textbox',{name:'消息',exact:true}),send=page.getByRole('button',{name:'发送',exact:true})
      await expect(send).toBeDisabled();await draft.fill('本地草稿');await expect(send).toBeEnabled();await send.click({trial:true})
      await alongside(draft,send)
      await expect(page.getByRole('button',{name:'选择订单'})).toHaveCount(actor==='user'?1:0)
      await expect(page.getByRole('group',{name:'消息附件'}).getByLabel('发图片')).toHaveCount(1)
      await capture(page,actor+'-room-draft');expect(errors).toEqual([])
    })
    test('登录方式、同意门槛与验证码',async({page,baseURL})=>{
      const {errors}=await isolate(page,baseURL!,'anonymous');await page.goto('/login')
      const get=page.getByRole('button',{name:'获取验证码'})
      await expect(get).toBeDisabled();await page.getByRole('checkbox').check();await expect(get).toBeEnabled()
      await alongside(page.getByRole('textbox',{name:'短信验证码'}),get)
      await page.getByRole('button',{name:'密码登录',exact:true}).click()
      await expect(page.getByLabel('密码',{exact:true})).toHaveAttribute('autocomplete','current-password')
      await alongside(page.getByRole('textbox',{name:'图形验证码'}),page.getByRole('button',{name:/刷新验证码/}))
      await capture(page,'anonymous-login-password');expect(errors).toEqual([])
    })
    test('订单入口、设置资产与交易流水',async({page,baseURL})=>{
      const {errors}=await isolate(page,baseURL!,'user');await page.goto('/account')
      await expect(page.getByRole('navigation',{name:'订单快捷入口'}).getByRole('link',{name:'全部订单'})).toHaveAttribute('href','/orders')
      await page.getByRole('link',{name:'设置',exact:true}).click()
      const nav=page.getByRole('navigation',{name:'权益与资产'})
      // Read both rows in the same frame: navigation may still translate the entire page.
      const assetRows=nav.locator('a[href="/wallet"],a[href="/account/membership"]')
      await expect(assetRows).toHaveCount(2)
      const [balanceRow,memberRow]=await assetRows.evaluateAll(els=>els.map(el=>el.getBoundingClientRect().toJSON()))
      expect(memberRow.top).toBeGreaterThanOrEqual(balanceRow.bottom-1)
      expect(memberRow.left).toBe(balanceRow.left);expect(memberRow.right).toBe(balanceRow.right)
      await nav.getByRole('link',{name:'余额与流水'}).click()
      const ledger=page.getByRole('region',{name:'交易流水'})
      await expect(ledger.getByRole('article')).toHaveCount(2)
      await expect(ledger.getByText('+¥12.20')).toBeVisible()
      await expect(ledger.getByText('−¥20.00')).toBeVisible()
      await ledger.getByRole('button',{name:'刷新余额与流水'}).click()
      await page.getByRole('link',{name:'充值',exact:true}).click();const choice=page.getByRole('radio',{name:/进阶套餐/});await choice.check();await expect(choice).toBeChecked()
      await capture(page,'user-recharge-selected');expect(errors).toEqual([])
    })
    test('领券切换与公告折叠',async({page,baseURL})=>{
      const {errors}=await isolate(page,baseURL!,'user');await page.goto('/account/coupons')
      await page.getByRole('button',{name:'我的优惠券'}).click();await expect(page.getByRole('heading',{name:'周末券'})).toBeVisible()
      await expect(page.getByRole('button',{name:'我的优惠券'})).toHaveAttribute('aria-pressed','true')
      await page.goto('/inbox');await page.getByRole('link',{name:'平台公告'}).click()
      const row=page.getByRole('button',{name:/排期公告/})
      await expect(row).toContainText('2026-01-08')
      await expect(page.getByText('周六正常接单')).toBeHidden();await row.click()
      await expect(page.getByText('周六正常接单')).toBeVisible()
      await capture(page,'user-inbox-announcement');expect(errors).toEqual([])
    })
    test('无未读时可返回全部',async({page,baseURL})=>{
      const quiet=await isolate(page,baseURL!,'user','quiet')
      await page.goto('/messages');const filter=page.getByRole('button',{name:'只看未读'})
      await filter.click();await expect(page.getByText('没有未读会话')).toBeVisible()
      await filter.click();await expect(page.getByRole('link',{name:/历史会话/})).toBeVisible()
      expect(quiet.errors).toEqual([])
    })
    test('拒绝的会话不展示输入框',async({page,baseURL})=>{
      const denied=await isolate(page,baseURL!,'user','denied')
      await page.goto('/messages/17')
      await expect(page.getByText('无权读取此会话')).toBeVisible()
      await expect(page.getByRole('textbox',{name:'消息',exact:true})).toHaveCount(0)
      expect(denied.requests).not.toContain('/common/chat/message/list');expect(denied.errors).toEqual([])
    })
    test('资料表单按昵称有效性启用保存，编辑草稿不发请求',async({page,baseURL})=>{
      const {errors,requests}=await isolate(page,baseURL!,'user')
      await page.goto('/account/profile');const field=page.getByRole('textbox',{name:'昵称'})
      await expect(field).toHaveValue('本地用户');const n=requests.length
      const picker=page.getByLabel('更换头像')
      await expect(picker).toHaveAttribute('accept','image/jpeg,image/png,image/webp')
      const chosen=page.waitForEvent('filechooser');await picker.click()
      expect((await chosen).isMultiple()).toBe(false)
      await field.fill('   ');await expect(page.getByRole('button',{name:'保存资料'})).toBeDisabled()
      await field.fill('本地改名');await expect(page.getByRole('button',{name:'保存资料'})).toBeEnabled()
      expect(requests).toHaveLength(n);expect(errors).toEqual([])
    })
    test('安全设置和隐私申请可取消，不产生写入',async({page,baseURL})=>{
      const {errors}=await isolate(page,baseURL!,'user')
      await page.emulateMedia({reducedMotion:'reduce'})
      await page.goto('/account/security');await page.getByRole('button',{name:'修改密码'}).click()
      await expect(page.getByLabel('当前密码')).toBeVisible()
      await page.getByRole('button',{name:'取消',exact:true}).click();await expect(page.getByLabel('当前密码')).toHaveCount(0)
      await page.goto('/account/privacy');await page.getByRole('button',{name:'申请注销账号'}).click()
      await expect(page.getByRole('button',{name:'确认提交申请'})).toBeVisible()
      await page.getByRole('button',{name:'取消',exact:true}).click();await expect(page.getByRole('button',{name:'申请注销账号'})).toBeVisible()
      expect(errors).toEqual([])
    })
    test('访客不可取得用户余额或会话',async({page,baseURL})=>{
      const {errors,requests}=await isolate(page,baseURL!,'anonymous')
      await page.goto('/wallet');await expect(page.getByRole('link',{name:'登录查看余额'})).toHaveAttribute('href',/login\?redirect=/)
      await page.goto('/messages');await expect(page.getByRole('link',{name:'登录查看消息'})).toBeVisible()
      await expect(page.getByRole('button',{name:'只看未读'})).toHaveCount(0)
      expect(requests).not.toContain('/user/wallet');expect(requests).not.toContain('/common/chat/session/list')
      await capture(page,'anonymous-messages-entry');expect(errors).toEqual([])
    })
  })
}
