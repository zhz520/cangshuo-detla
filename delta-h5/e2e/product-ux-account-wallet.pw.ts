import { expect, test, type Page } from '@playwright/test'

type Role = 'user' | 'player'
interface Reply { role?: Role; data: () => unknown; code?: number | (()=>number) }
const read=(role: Role, data: unknown):Reply=>({role,data:()=>data})
const localToken=(role:Role)=>'local-account-layout-'+role

// No API fallthrough: constrain the origin, method and credential independently of the UI.
async function isolate(page:Page, origin:string, roles:Role[], routes:Record<string,Reply>, staff=''){
  const errors:string[]=[], calls:string[]=[]
  await page.addInitScript(({origin,pairs})=>{
    if(location.origin!==origin || sessionStorage.getItem('seeded-account-layout'))return
    sessionStorage.setItem('seeded-account-layout','1')
    for(const [role,value] of pairs)localStorage.setItem('delta-h5:session:'+location.host+':'+role,value)
  },{origin,pairs:roles.map(role=>[role,localToken(role)])})
  page.on('pageerror',e=>errors.push(e.message))
  await page.context().routeWebSocket('**/*',socket=>{
    const url=new URL(socket.url());if(url.host!==new URL(origin).host||url.pathname!=='/ws/chat')errors.push('unexpected socket')
  })
  const replies:Record<string,Reply>={
    'GET /system/config/site':{data:()=>({age_confirmation_enabled:'false',staff_web_url:staff,wx_pay_enabled:'true',wx_pay_official_enabled:'true'})},
    'GET /system/config/theme':{data:()=>({id:'default',userSwitchEnabled:'true',userThemeOptions:'default,dark'})},
    'GET /workbench/summary':read('user',{systemUnread:4,chatUnread:0}), ...routes,
  }
  await page.context().route('**/*',async route=>{
    const req=route.request(),u=new URL(req.url())
    if(u.origin!==origin){errors.push('external '+u.hostname);return route.abort()}
    if(!u.pathname.startsWith('/api/'))return route.continue()
    const key=req.method()+' '+u.pathname.slice(4), reply=replies[key]
    calls.push(key)
    if(!reply || (reply.role&&!roles.includes(reply.role)) || req.headers().authorization!==(reply.role?'Bearer '+localToken(reply.role):undefined)){
      errors.push('unexpected endpoint or actor: '+key);return route.fulfill({json:{code:403,msg:'测试未授权'}})
    }
    return route.fulfill({json:{code:typeof reply.code==='function'?reply.code():reply.code??200,data:reply.data()}})
  })
  return {errors,calls}
}
const customerReads={
  'GET /user/profile':read('user',{id:14,nickname:'测试客户'}),
  'GET /user/wallet':read('user',{balance:'28.20'}),
}
for(const status of ['NONE','PENDING','FROZEN','REJECTED','ACTIVE']){
  test('客户工作入口按服务端打手资格显示：'+status,async({page,baseURL})=>{
    const active=status==='ACTIVE'
    const {calls,errors}=await isolate(page,baseURL!,['user'],{
      ...customerReads,'GET /player/apply/status':read('user',{registered:status!=='NONE',status}),
      'GET /user/membership':read('user',{enabled:true,tier:{name:'铂金会员'}}),
    })
    // 资格来自独立接口，不应等待头像等非关键资源完成 window.load。
    await page.goto('/account',{waitUntil:'domcontentloaded'})
    await expect(page.getByText('¥28.20')).toBeVisible()
    await expect.poll(()=>calls).toContain('GET /player/apply/status')
    await expect(page.getByRole('link',{name:/打手工作台/})).toHaveCount(active?1:0)
    await expect(page.getByRole('img',{name:'认证打手'})).toHaveCount(active?1:0)
    await expect(page.getByText('铂金会员',{exact:true})).toBeVisible()
    await expect(page.getByRole('link',{name:/工作人员/})).toHaveCount(0)
    await page.getByRole('link',{name:'设置',exact:true}).click()
    await expect(page.getByRole('link',{name:'入驻申请与进度'})).toHaveAttribute('href','/work/player/apply')
    await expect(page.getByRole('link',{name:'待办事项'})).toHaveAttribute('href','/work/tasks')
    await expect(page.getByRole('link',{name:/工作人员/})).toHaveCount(0)
    expect(calls).not.toContain('GET /player/profile');expect(errors).toEqual([])
  })
}
test('独立打手会话不读取客户资产或冒充客户会员',async({page,baseURL})=>{
  const {errors,calls}=await isolate(page,baseURL!,['player'],{
    'GET /player/profile':read('player',{status:'ACTIVE',nickname:'测试打手'}),
  })
  await page.goto('/account')
  await expect(page.getByRole('link',{name:/打手工作台/})).toHaveAttribute('href','/work/player')
  await expect(page.getByRole('link',{name:'待办事项'})).toHaveAttribute('href','/work/tasks?role=player')
  await expect(page.getByRole('link',{name:'登录账号'})).toBeVisible()
  await expect(page.getByRole('img',{name:'认证打手'})).toBeVisible()
  await page.getByRole('link',{name:'设置',exact:true}).click()
  await expect(page.getByRole('heading',{name:'账号与安全'})).toBeVisible()
  await expect(page.getByRole('button',{name:/退出/})).toHaveCount(0)
  expect(calls.filter(key=>key.includes('/user/'))).toEqual([])
  expect(errors).toEqual([])
})
test('设置按用途分组，独立工作人员登录不携带客户身份，退出须确认且仅影响客户',async({page,baseURL})=>{
  const {errors,calls}=await isolate(page,baseURL!,['user','player'],{
    'POST /auth/logout':read('user',null),
  },'https://staff.fixture.invalid')
  await page.goto('/account/services')
  const groups=['外观与偏好','权益与资产','账号与安全','通知设置','服务与记录','关于']
  for(const name of groups)await expect(page.getByRole('navigation',{name,exact:true})).toBeVisible()
  await expect(page.getByRole('navigation',{name:'通知设置'}).getByRole('link',{name:/通知.*4/})).toHaveAttribute('href','/inbox')
  await page.getByRole('link',{name:'工作人员登录'}).click()
  await expect(page.getByRole('link',{name:'进入工作人员后台'})).toHaveAttribute('href','https://staff.fixture.invalid/h5/login?from=customer-h5')
  await page.goBack()
  const quit=page.getByRole('button',{name:'退出登录'}),confirm=page.getByRole('dialog',{name:'退出当前账号？'})
  await quit.click();await expect(confirm).toBeVisible();await confirm.getByRole('button',{name:'取消'}).click()
  await expect(quit).toBeFocused();expect(calls).not.toContain('POST /auth/logout')
  await quit.click();await confirm.getByRole('button',{name:'确认退出'}).click()
  await expect(quit).toHaveCount(0)
  const stored=(role:string)=>page.evaluate(r=>!!localStorage.getItem('delta-h5:session:'+location.host+':'+r),role)
  expect(await stored('user')).toBe(false);expect(await stored('player')).toBe(true)
  expect(calls.filter(x=>x==='POST /auth/logout')).toHaveLength(1);expect(errors).toEqual([])
})
test('微信解绑：取消无写入；确认一次后回读，刷新保持未绑定',async({page,baseURL})=>{
  let bound=true
  const {errors,calls}=await isolate(page,baseURL!,['user','player'],{
    'GET /user/auth/wechat/security':{role:'user',data:()=>({phoneBound:true,phone:'测试手机',wechatBound:bound,wechatAvailable:true,passwordLoginEnabled:true,passwordSet:true})},
    'DELETE /user/auth/wechat/bind':{role:'user',data:()=>{bound=false;return null}},
  })
  await page.goto('/account/security')
  const unbind=page.getByRole('button',{name:'解绑微信',exact:true})
  const panel=page.getByRole('dialog',{name:'解绑微信？'})
  await unbind.click();await expect(panel).toContainText('解绑后可用手机号登录')
  await expect(panel.getByRole('button',{name:'取消'})).toBeFocused()
  await page.keyboard.press('Escape');await expect(unbind).toBeFocused();expect(bound).toBe(true)
  expect(calls.filter(x=>x.startsWith('DELETE '))).toHaveLength(0)
  await unbind.click();await panel.getByRole('button',{name:'确认解绑'}).click()
  await expect(page.getByText('未绑定',{exact:true})).toBeVisible()
  await expect(unbind).toHaveCount(0);await page.reload()
  await expect(page.getByText('未绑定',{exact:true})).toBeVisible()
  expect(calls.filter(x=>x.startsWith('DELETE '))).toHaveLength(1)
  expect(calls.filter(x=>x.endsWith('/security')).length).toBeGreaterThanOrEqual(3);expect(errors).toEqual([])
})
test('收藏行可保留，确认取消后重读；已下架商品不提供错误入口',async({page,baseURL})=>{
  let listed=true
  const {errors,calls}=await isolate(page,baseURL!,['user'],{
    'GET /user/favorites':{role:'user',data:()=>({records:[
      ...(listed?[{id:21,name:'双排服务',status:1,price:12}]:[]),{id:22,name:'旧服务',status:0},
    ],pages:1})},
    'DELETE /user/favorites/21':{role:'user',data:()=>{listed=false;return null}},
  })
  await page.goto('/account/library')
  const row=page.getByRole('article').filter({hasText:'双排服务'})
  await expect(row.getByRole('link')).toHaveAttribute('href','/products/21')
  await expect(page.getByRole('article').filter({hasText:'旧服务'}).getByRole('link')).toHaveCount(0)
  await row.getByRole('button',{name:'取消收藏'}).click();await row.getByRole('button',{name:'保留'}).click()
  expect(listed).toBe(true)
  await row.getByRole('button',{name:'取消收藏'}).click();await row.getByRole('button',{name:'确认取消收藏'}).click()
  await expect(row).toHaveCount(0);await page.reload()
  await expect(page.getByText('旧服务（已下架）')).toBeVisible();await expect(row).toHaveCount(0)
  expect(calls.filter(x=>x.startsWith('DELETE '))).toHaveLength(1);expect(errors).toEqual([])
})
test('通知读取失败原地重试只读状态，不重放微信绑定',async({page,baseURL})=>{
  let fail=true
  const {errors,calls}=await isolate(page,baseURL!,['user'],{
    'GET /common/wechat/binding':{role:'user',code:()=>fail?503:200,data:()=>({licensed:true,enabled:true,bound:true,templateReady:true})},
  })
  await page.goto('/account/wechat-notifications')
  await expect(page.getByRole('alert')).toContainText('通知状态加载失败')
  fail=false;await page.getByRole('button',{name:'重新读取通知状态'}).click()
  await expect(page.getByText('已绑定',{exact:true})).toBeVisible()
  expect(calls.filter(x=>x==='GET /common/wechat/binding')).toHaveLength(2)
  expect(calls.filter(x=>!x.startsWith('GET '))).toEqual([]);expect(errors).toEqual([])
})
test('实名待审页仅显示服务端脱敏证件和审核说明，不能重复提交',async({page,baseURL})=>{
  const {errors,calls}=await isolate(page,baseURL!,['user'],{
    'GET /user/identity/status':read('user',{available:true,status:'PENDING',idNumberMasked:'测************试',reviewNote:'排队审核'}),
  })
  await page.goto('/account/identity')
  await expect(page.getByRole('heading',{name:'审核中'})).toBeVisible()
  await expect(page.getByText('测************试',{exact:true})).toBeVisible()
  await expect(page.getByText('排队审核')).toBeVisible();await expect(page.locator('form')).toHaveCount(0)
  await page.getByRole('button',{name:'刷新审核状态'}).click()
  await expect.poll(()=>calls.filter(x=>x==='GET /user/identity/status').length).toBe(2)
  expect(errors).toEqual([])
})
test('仅赠额变化也必须重选套餐，不提前发起支付',async({page,baseURL})=>{
  let bonus='4.00'
  const {errors,calls}=await isolate(page,baseURL!,['user'],{
    'GET /user/wallet':customerReads['GET /user/wallet'],
    'GET /system/recharge-packages':{data:()=>[{id:'weekend',name:'周末套餐',amount:'20.00',bonus,enabled:true}]},
  })
  await page.goto('/wallet/recharge')
  const radio=page.getByRole('radio',{name:/周末套餐/}),pay=page.getByRole('button',{name:'立即微信充值'})
  await radio.check();bonus='2.00';await pay.click()
  await expect(page.getByRole('alert')).toContainText('套餐金额或赠送余额已变化')
  await expect(radio).not.toBeChecked();await expect(pay).toBeDisabled();await expect(page.getByText(/预计到账 ¥22.00/)).toBeVisible()
  await radio.check();await expect(pay).toBeEnabled()
  expect(calls.filter(x=>x.startsWith('POST'))).toEqual([]);expect(errors).toEqual([])
})
