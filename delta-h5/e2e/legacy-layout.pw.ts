import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect,type Route } from '@playwright/test'
import { fixtureApi,test } from './apiFixture'
const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
const url=(r:Route)=>new URL(r.request().url())

test('分类还原左侧一级、右侧二级和横排商品，详情返回保留筛选',async({page})=>{
  const reads:string[][]=[]
  await fixtureApi(page,r=>{
    const u=url(r),p=u.pathname
    if(p.endsWith('/category/tree'))return ok(r,[{id:1,name:'护航',children:[{id:11,name:'双人护航'}]},{id:2,name:'上分',children:[{id:21,name:'双排冲分'}]}])
    if(p.endsWith('/product/list')){
      reads.push([u.searchParams.get('parentCategoryId')??'',u.searchParams.get('categoryId')??'',u.searchParams.get('keyword')??''])
      return ok(r,{records:[{id:5,name:'体验服务',subtitle:'一起上分',price:20}],pages:1})
    }
    if(p.endsWith('/app/product/5'))return ok(r,{product:{id:5,name:'体验服务',price:20}})
    return ok(r,{})
  })
  await page.goto('/catalog')
  await expect(page.getByRole('link',{name:'搜索商品'})).toBeVisible()
  await expect(page.getByRole('textbox',{name:'服务名称'})).toHaveCount(0)
  await page.getByRole('link',{name:'搜索商品'}).click()
  await page.getByRole('textbox',{name:'服务名称'}).fill('体验')
  await page.getByRole('button',{name:'搜索',exact:true}).click()
  const rail=page.getByRole('navigation',{name:'筛选分类'})
  await rail.getByRole('link',{name:'护航',exact:true}).click()
  const children=page.getByRole('navigation',{name:'子分类'})
  await expect(children.getByRole('link',{name:'双排冲分'})).toHaveCount(0)
  await children.getByRole('link',{name:'双人护航'}).click()
  await expect.poll(()=>reads.at(-1)).toEqual(['1','11','体验'])
  const list=page.getByRole('region',{name:'商品列表'})
  await expect(list.getByText('一起上分')).toBeVisible()
  await list.getByRole('link',{name:/体验服务/}).click()
  await expect(page.getByRole('heading',{name:'体验服务'})).toBeVisible()
  await page.getByRole('button',{name:'返回',exact:true}).click()
  await expect(children.getByRole('link',{name:'双人护航'})).toHaveAttribute('aria-current','true')
  await expect(page.getByRole('textbox',{name:'服务名称'})).toHaveValue('体验')
})

test('首页更多菜单使用服务端推荐排序，结果回到原位置',async({page})=>{
  await fixtureApi(page,r=>{
    const u=url(r)
    if(u.pathname==='/api/public/bootstrap')return ok(r,homeBootstrap({products:[{id:71,name:'默认推荐商品'}]}))
    if(u.pathname==='/api/product/recommend'){
      expect(u.searchParams.get('orderBy')).toBe('price_desc')
      return ok(r,[{id:71,name:'按价格返回的商品'}])
    }
    return ok(r,[])
  })
  await page.goto('/')
  await expect(page.getByText('默认推荐商品')).toBeVisible()
  await page.getByRole('button',{name:'更多',exact:true}).click()
  const menu=page.getByRole('dialog',{name:'商品排序'})
  await menu.getByRole('button',{name:'价格由高到低'}).click()
  await expect(menu).not.toBeVisible()
  await expect(page.getByText('按价格返回的商品')).toBeVisible()
  await expect(page).toHaveURL(/\/$/)
})

const captcha='data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII='

test('打手端四个页签保持同一底栏，收益和订单状态使用打手身份',async({page})=>{
  const statuses:string[]=[], reads:{screen:string;path:string;role:string}[]=[]
  await page.addInitScript(()=>{
    localStorage.setItem('delta-h5:session:'+location.host+':user','user-credentials')
    localStorage.setItem('delta-h5:session:'+location.host+':player','player-credentials')
  })
  await fixtureApi(page,r=>{
    const u=url(r),p=u.pathname,screen=new URL(page.url()).pathname
    expect(r.request().method(),p).toBe('GET')
    function actor(role:'user'|'player'|'public'){
      expect(r.request().headers().authorization,p+' on '+screen).toBe(role==='public'?undefined:'Bearer '+role+'-credentials')
      reads.push({screen,path:p,role})
    }
    // SecurityConfig assigns this exact GET to USER, before the PLAYER workspace matcher.
    if(p==='/api/player/apply/status'){
      expect(screen).toBe('/account');actor('user')
      return ok(r,{registered:true,status:'ACTIVE'})
    }
    if(p.startsWith('/api/player/')){
      expect(screen).toMatch(/^\/work\/player(?:\/|$)/);actor('player')
      if(p==='/api/player/profile')return ok(r,{id:32,nickname:'验收打手',isOnline:1,status:'ACTIVE'})
      if(p==='/api/player/home')return ok(r,{wallet:{totalIncome:'120.34',balance:'50.00'},todayIncome:20,todayCompleted:1})
      if(p==='/api/player/order/hall')return ok(r,{records:[{id:19,productName:'大厅待接订单',status:'PAID',amount:20}],pages:1})
      if(p==='/api/player/work/my'){
        const status=u.searchParams.get('status')??''
        statuses.push(status)
        return ok(r,{records:status==='ASSIGNED'?[{id:18,productName:'待处理单',status}]:[],pages:1})
      }
    }
    if(p==='/api/common/chat/session/list'){
      expect(screen).toBe('/work/player/messages');actor('player')
      expect(u.searchParams.get('chatRole')).toBe('PLAYER')
      return ok(r,[{id:44,targetType:'USER',targetName:'打手测试会话',status:'ACTIVE'}])
    }
    if(p==='/api/workbench/summary'){actor(screen==='/account'?'user':'player');return ok(r,{systemUnread:0,chatUnread:0})}
    if(p.startsWith('/api/user/')){
      expect(screen).toBe('/account');actor('user')
      if(p==='/api/user/profile')return ok(r,{id:11,nickname:'验收客户'})
      if(p==='/api/user/wallet')return ok(r,{balance:'11.00'})
      if(p==='/api/user/membership')return ok(r,{enabled:false})
    }
    if(['/api/product/category/tree','/api/system/notice/active','/api/system/config/site'].includes(p)){
      actor('public');return ok(r,p.endsWith('/site')?{}:[])
    }
    throw new Error('未声明读取 '+p+' on '+screen)
  })
  await page.goto('/work/player')
  await expect(page.getByRole('link',{name:'我的收益'})).toContainText('¥120.34')
  await expect(page.getByRole('region',{name:'待处理订单'}).getByRole('link',{name:'待处理单'})).toBeVisible()
  const nav=page.getByRole('navigation',{name:'打手导航'})
  await expect(nav.getByRole('link')).toHaveCount(4)
  await nav.evaluate(e=>e.setAttribute('data-same-node','true'))
  await nav.getByRole('link',{name:'大厅',exact:true}).click()
  await expect(page.getByText('大厅待接订单',{exact:true})).toBeVisible()
  await expect(nav).toHaveAttribute('data-same-node','true')
  await nav.getByRole('link',{name:'订单',exact:true}).click()
  await expect(nav).toHaveAttribute('data-same-node','true')
  await page.getByRole('navigation',{name:'接单状态'}).getByRole('link',{name:'待接单'}).click()
  await expect(page.getByText('待处理单')).toBeVisible()
  await expect.poll(()=>statuses.at(-1)).toBe('ASSIGNED')
  await nav.getByRole('link',{name:'消息',exact:true}).click()
  await expect(page.getByRole('link',{name:/打手测试会话/})).toBeVisible()
  await expect(nav).toHaveAttribute('data-same-node','true')
  await nav.getByRole('link',{name:'我的',exact:true}).click()
  await expect(nav).toHaveAttribute('data-same-node','true')
  await page.getByRole('link',{name:'返回用户端'}).click()
  await expect(page.getByRole('navigation',{name:'主导航'})).toBeVisible()
  await expect(page.getByRole('link',{name:'验收客户'})).toBeVisible()
  await expect(page.getByRole('link',{name:/打手工作台/})).toHaveAttribute('href','/work/player')
  expect(reads).toContainEqual({screen:'/account',path:'/api/player/apply/status',role:'user'})
  expect(await page.evaluate(()=>localStorage.getItem('delta-h5:session:'+location.host+':player'))).toBe('player-credentials')
  await test.info().attach('role-audit',{body:JSON.stringify(reads,null,2),contentType:'application/json'})
})

test('大厅立即接单复用验证码，取消不写入，成功后刷新大厅',async({page})=>{
  let accepted=false,device='',writes=0,reads=0
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':player','player-hall-test'))
  await fixtureApi(page,r=>{
    const u=url(r),p=u.pathname
    if(p.startsWith('/api/player/'))expect(r.request().headers().authorization).toBe('Bearer player-hall-test')
    if(p.endsWith('/category/tree'))return ok(r,[{id:2,name:'体验单',children:[{id:21,name:'双人'}]}])
    if(p.endsWith('/hall')){
      reads++
      return ok(r,{records:accepted?[]:[{id:7,productName:'可接体验',amount:100,commissionRate:0.2,requiredPlayerCount:1,status:'PAID'}],pages:1})
    }
    if(p.endsWith('/accept-challenge')){device=u.searchParams.get('deviceId')??'';return ok(r,{required:true,image:captcha,captchaId:'one-proof'})}
    if(p.endsWith('/accept')){
      expect(r.request().postDataJSON()).toEqual({deviceId:device,captchaId:'one-proof',captchaCode:'123456'})
      writes++;accepted=true;return ok(r,null)
    }
    return ok(r,[])
  })
  await page.goto('/work/player/hall')
  await expect(page.getByText('预计到手 ¥80.00')).toBeVisible()
  const accept=page.getByRole('button',{name:'立即接单'})
  const dialog=page.getByRole('dialog',{name:'接单验证'})
  await accept.click()
  await expect(dialog.getByRole('textbox',{name:'接单验证码'})).toBeVisible()
  await dialog.getByRole('button',{name:'取消'}).click()
  expect(writes).toBe(0)
  await accept.click()
  await dialog.getByRole('textbox',{name:'接单验证码'}).fill('123456')
  await dialog.getByRole('button',{name:'确认接单'}).click()
  await expect(page.getByText('已接单',{exact:true})).toBeVisible()
  await expect(accept).toHaveCount(0)
  expect(reads).toBe(2)
  expect(writes).toBe(1)
})


test('重建收益概览和提现明细，用服务端数字并遮盖收款账号',async({page})=>{
  await page.addInitScript(()=>{
    localStorage.setItem('delta-h5:session:'+location.host+':user','wrong-role')
    localStorage.setItem('delta-h5:session:'+location.host+':player','player-finance-fixture')
  })
  await fixtureApi(page,r=>{
    const p=url(r).pathname
    if(p.startsWith('/api/player/'))expect(r.request().headers().authorization).toBe('Bearer player-finance-fixture')
    if(p.endsWith('/earnings/summary'))return ok(r,{
      balance:'94.00',pendingIncome:'16.00',totalIncome:'200.00',pendingRefundRecovery:'3.00',
      rewardIncome:10,monthIncome:80,weekIncome:20,todayIncome:9,totalOrders:11,monthOrders:3,avgOrderAmount:20,completionRate:'91',
    })
    if(p.endsWith('/earnings/detail'))return ok(r,{records:[{id:15,type:'REWARD_INCOME',amount:10,relatedOrderId:77,remark:'服务评价打赏'}],pages:1})
    if(p.endsWith('/earnings/pending'))return ok(r,[])
    if(p.endsWith('/withdraw/5'))return ok(r,{
      id:5,amount:40,status:'COMPLETED',accountTypeSnapshot:'ALIPAY',accountNameSnapshot:'测试收款人',
      accountNoSnapshot:'1234560077',createdAt:'2026-11-20 12:00:00',processedAt:'2026-11-21 13:00:00',
    })
    return ok(r,{})
  })
  await page.goto('/work/player/earnings')
  await expect(page.getByText('退款待追回 ¥3.00，后续收益优先抵扣')).toBeVisible()
  await expect(page.getByText('91%',{exact:true})).toBeVisible()
  await expect(page.getByText('¥80.00')).toBeVisible()
  await page.getByRole('link',{name:'收益明细',exact:true}).click()
  await expect(page.locator('.screen:not([inert])').getByText('来源订单 77')).toBeVisible()
  await expect(page.locator('.screen:not([inert])').getByText('服务评价打赏')).toBeVisible()
  await page.goto('/work/player/withdraw/history/5')
  await expect(page.getByRole('heading',{name:'已到账',exact:true})).toBeVisible()
  await expect(page.getByText('¥40.00',{exact:true})).toBeVisible()
  await expect(page.getByText('测试收款人')).toBeVisible()
  await expect(page.getByText('尾号 0077')).toBeVisible()
  await expect(page.getByText('1234560077')).toHaveCount(0)
  await expect(page.getByText('2026-11-21 13:00:00')).toBeVisible()
})


test('会员进度、优惠券门槛和邀请汇总按照旧版真实字段回读',async({page})=>{
  let claimed=false
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','benefits-fixture'))
  await fixtureApi(page,r=>{
    const p=url(r).pathname
    if(p.startsWith('/api/user/'))expect(r.request().headers().authorization).toBe('Bearer benefits-fixture')
    if(p.endsWith('/user/membership'))return ok(r,{enabled:true,tier:{name:'黄金',minSpend:100,discountRate:.9},netSpend:150,nextTier:{name:'铂金'},nextThreshold:300})
    if(p.endsWith('/coupons/available'))return ok(r,claimed?[]:[{id:12,name:'满百券',type:'AMOUNT',coupon_value:10,min_spend:100}])
    if(p.endsWith('/coupons/mine'))return ok(r,claimed?[{id:42,name:'满百券',type:'AMOUNT',coupon_value:10,min_spend:100,status:'AVAILABLE'}]:[])
    if(p.endsWith('/coupons/12/claim')){
      expect(r.request().method()).toBe('POST')
      claimed=true;return ok(r,null)
    }
    if(p.endsWith('/user/invites'))return ok(r,{code:'ABCD2345',invitedCount:3,rewardTotal:12.5,relations:[{status:'REWARDED',created_at:'2026-11-15 10:23:00'}]})
    return ok(r,{})
  })
  await page.goto('/account/membership')
  await expect(page.getByRole('progressbar',{name:'会员升级进度'})).toHaveAttribute('value','25')
  await expect(page.getByText('再消费 ¥150.00 升级')).toBeVisible()
  await page.goto('/account/coupons')
  await expect(page.getByText('满 ¥100.00 可用')).toBeVisible()
  await page.getByRole('button',{name:'领取',exact:true}).click()
  await page.getByRole('button',{name:'我的优惠券'}).click()
  await expect(page.getByText('可使用',{exact:true})).toBeVisible()
  await page.goto('/account/invites')
  await expect(page.getByText('已邀请 3 人')).toBeVisible()
  await expect(page.getByText('累计奖励 ¥12.50')).toBeVisible()
  await expect(page.getByText('2026-11-15')).toBeVisible()
  await expect(page.getByLabel('邀请链接')).toHaveValue(/\/\?invite=ABCD2345$/)
})

test('旧首页邀请链接在浏览后登录仍提交邀请码，认证成功后清除',async({page})=>{
  await fixtureApi(page,r=>{
    const p=url(r).pathname
    if(p==='/api/public/bootstrap')return ok(r,homeBootstrap())
    if(p.endsWith('/login-policy'))return ok(r,{phoneEnabled:true,available:true})
    if(p.endsWith('/captcha'))return ok(r,{captchaId:'fixture-id',image:captcha})
    if(p.endsWith('/sms-code'))return ok(r,{requestId:'test-sms',retryAfter:60})
    if(p.endsWith('/h5-login')){
      expect(r.request().postDataJSON().inviteCode).toBe('ABCD2345')
      return ok(r,{token:'audited-customer'})
    }
    return ok(r,[])
  })
  await page.goto('/?invite=abcd2345')
  await page.getByRole('navigation',{name:'主导航'}).getByRole('link',{name:'我的'}).click()
  await page.getByRole('link',{name:'登录账号'}).click()
  await page.getByRole('checkbox').check()
  await expect(page.getByRole('img',{name:'图形验证码'})).toBeVisible()
  await page.getByLabel('手机号',{exact:true}).fill('13900000000')
  await page.getByLabel('图形验证码',{exact:true}).fill('123456')
  await page.getByRole('button',{name:'获取验证码'}).click()
  await page.getByLabel('短信验证码',{exact:true}).fill('123456')
  await page.getByRole('button',{name:'继续',exact:true}).click()
  await expect(page).toHaveURL(url => url.pathname === '/account')
  await expect(page.getByRole('link',{name:'登录账号'})).toHaveCount(0)
  expect(await page.evaluate(()=>sessionStorage.getItem('delta-h5:customer-referral'))).toBeNull()
})

test('年龄提示按租户开关，不允许未满 18 岁跳过或加载业务页面',async({page})=>{
  let reads=0
  await fixtureApi(page,r=>{
    const p=url(r).pathname
    if(p.endsWith('/app/product/41')){reads++;return ok(r,{product:{id:41,name:'年龄门槛商品'}})}
    return ok(r,{})
  })
  await page.route('**/api/system/config/site?view=age-confirmation',r=>ok(r,{age_confirmation_enabled:'true'}))
  await page.goto('/products/41')
  await expect(page.getByRole('dialog',{name:'您是否已满 18 岁？'})).toBeVisible()
  await page.getByRole('button',{name:'未满 18 岁',exact:true}).click()
  await expect(page.getByRole('dialog',{name:'未满 18 岁暂不可进入'})).toBeVisible()
  await page.keyboard.press('Escape')
  expect(reads).toBe(0)
  await page.getByRole('button',{name:'返回',exact:true}).click()
  await page.getByRole('button',{name:'已满 18 岁',exact:true}).click()
  await expect(page.getByRole('heading',{name:'年龄门槛商品'})).toBeVisible()
  expect(reads).toBe(1)
  await page.reload()
  await expect(page.getByRole('heading',{name:'年龄门槛商品'})).toBeVisible()
  await expect(page.getByRole('dialog')).toHaveCount(0)
})

test('年龄配置首次错误时提示重试，未获配置不进入商城',async({page})=>{
  let attempt=0
  await fixtureApi(page,r=>ok(r,{}))
  await page.route('**/api/system/config/site?view=age-confirmation',r=>++attempt===1
    ?r.fulfill({status:503,json:{code:503,msg:'配置暂不可读'}})
    :ok(r,{age_confirmation_enabled:'false'}))
  await page.goto('/catalog')
  await expect(page.getByRole('navigation',{name:'主导航'})).toHaveCount(0)
  await page.getByRole('button',{name:'重新加载'}).click()
  await expect(page.getByRole('navigation',{name:'主导航'})).toBeVisible()
})
