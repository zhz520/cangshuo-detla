import { expect, type Page } from '@playwright/test'
import { test } from './apiFixture'

const siteLogo = '/file/fixture-site.png'
const otherLogo = '/file/fixture-other.png'
const storedAvatar = '/file/fixture-user.png'
const uploadedAvatar = '/file/2026/12/06/fixture-new.png'
const failedAvatar = '/file/fixture-missing.png'
const customBadge = '/file/fixture/2026/12/01/12345678-1234-1234-1234-123456789abc.png'
const defaultAvatar = '/static/images/delta-default-avatar.png'
const image = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII=', 'base64')

async function isolate(page:Page, origin:string, options:{
  signIn?:boolean; theme?:string; rank?:number; logo?:string; avatar?:string; alias?:string
  iconKey?:string; iconUrl?:string; iconSize?:number
} = {}) {
  const problems:string[] = [], saved:unknown[] = [], uploads:string[] = [], assetRequests:string[] = []
  const publicReads:string[] = [], privateReads:string[] = []
  let review:{id:number; status:'PENDING'; requestedNickname:string; requestedAvatar:string}|null = null
  const owner = { id:800123, uid:'800123', nickname:'隔离测试用户', avatar:options.avatar ?? '' }
  const rank = options.rank ?? 3
  const tier = {code:'FIXTURE',name:rank >= 6 ? '曜黑流金' : '本级会员',rank,
    iconKey:options.iconKey,iconUrl:options.iconUrl,iconSize:options.iconSize ?? 22,discountRate:0.95,minSpend:100}
  const membership = {enabled:true,tier,nextTier:rank >= 6 ? null : {name:'下一等级',minSpend:200},netSpend:150,nextThreshold:200}
  await page.addInitScript(({ origin, signIn }) => {
    if (location.origin === origin && signIn) localStorage.setItem('delta-h5:session:'+location.host+':user','fixture-c')
  }, { origin, signIn:options.signIn })
  await page.routeWebSocket('**/*', socket => {
    const url = new URL(socket.url())
    const aliasDevHmr = !!options.alias && url.host === new URL(options.alias).host
      && url.searchParams.has('token') && !url.pathname.startsWith('/api/')
    if (url.host !== new URL(origin).host && !aliasDevHmr) problems.push('unexpected socket origin')
  })
  await page.route('**/*', async route => {
    const req = route.request(), url = new URL(req.url()), path = url.pathname
    const alias = url.origin === options.alias
    if (url.origin !== origin && !alias) {
      problems.push('unexpected request origin'); return route.abort()
    }
    if (path.startsWith('/file/')) {
      assetRequests.push(url.origin+path)
      if (path === failedAvatar) return route.fulfill({status:404,body:''})
      if ([siteLogo,otherLogo,storedAvatar,uploadedAvatar,customBadge].includes(path)) {
        return route.fulfill({contentType:'image/png',body:image})
      }
      problems.push('unregistered image'); return route.abort()
    }
    if (!path.startsWith('/api/')) return route.continue()

    const ok = (data:unknown) => route.fulfill({json:{code:200,data}})
    const reject = () => {
      problems.push(req.method()+' '+path)
      return route.fulfill({status:400,json:{code:400,msg:'未配置的测试接口'}})
    }
    const auth = req.headers().authorization
    if (['/api/system/config/site','/api/system/config/theme','/api/system/notice/active','/api/user/auth/login-policy'].includes(path)) {
      if (auth || req.method() !== 'GET') return reject()
      if (path.endsWith('/config/site')) {
        return ok(url.searchParams.has('view') ? {age_confirmation_enabled:'false'} : {site_logo:alias ? otherLogo : options.logo ?? siteLogo})
      }
      if (path.endsWith('/theme')) return ok({id:options.theme ?? 'default',userSwitchEnabled:'false'})
      if (path.endsWith('/login-policy')) return ok({available:false})
      return ok([])
    }
    const publicHomeId = path.match(/^\/api\/app\/users\/(\d+)\/home$/)?.[1]
    if (publicHomeId) {
      if (auth || req.method() !== 'GET') return reject()
      publicReads.push(publicHomeId)
      if (publicHomeId === '9007199254740993') return ok({
        id:publicHomeId,nickname:'公开会员昵称',avatar:defaultAvatar,
        membership:{code:'FIXTURE',name:'公开等级',rank:7,iconKey:'lv7',iconSize:28},
        verifiedPlayer:true,playerId:'117',playerCard:{playerId:'117',nickname:'认证打手',onlineStatus:true},
        reviewCount:3,showReviews:true,showFollows:false,companionDays:8,joinedAt:'2025-11-24',
      })
      if (publicHomeId === String(owner.id)) return ok({id:publicHomeId,nickname:owner.nickname,avatar:owner.avatar})
      return route.fulfill({status:404,json:{code:404,msg:'用户不存在或已不可用'}})
    }
    if (path === '/api/app/users/9007199254740993/reviews' && !auth && req.method()==='GET') return ok({total:0,rows:[]})
    if (alias || !options.signIn || auth !== 'Bearer fixture-c') return reject()
    if (path === '/api/common/file/upload' && req.method() === 'POST') {
      uploads.push(req.headers()['content-type'] ?? '')
      return ok(uploadedAvatar)
    }
    if (path === '/api/user/profile' && req.method() === 'PUT') {
      const body = req.postDataJSON()
      saved.push(body)
      review = {id:1,status:'PENDING',requestedNickname:body.nickname,requestedAvatar:body.avatar}
      return ok(null)
    }
    if (req.method() !== 'GET') return reject()
    privateReads.push(path)
    if (path === '/api/user/profile') return ok({...owner,profileReview:review})
    if (path === '/api/user/membership') return ok(membership)
    if (path === '/api/player/apply/status') return ok({registered:true,status:'ACTIVE'})
    if (path === '/api/user/wallet') return ok({balance:12})
    if (path === '/api/workbench/summary') return ok({systemUnread:0,chatUnread:0})
    if (path === '/api/common/chat/session/list') return ok([
      {id:31,targetName:'测试会话',unreadCount:0,avatar:''},
      {id:32,targetName:'实际头像',unreadCount:0,avatar:storedAvatar},
      {id:33,targetName:'损坏头像',unreadCount:0,avatar:failedAvatar},
    ])
    if (path === '/api/order/my') return ok({records:[{
      id:51,orderNo:'FIXTURE-51',productName:'测试订单',playerName:'测试打手',amount:10,status:'ASSIGNED',
    }],pages:1})
    return reject()
  })
  page.on('pageerror', e => problems.push(e.message))
  return {problems, saved, uploads, assetRequests, publicReads, privateReads}
}

test('个人主页冷入口不读私有资料，登录回跳删除临时参数', async ({page,baseURL}) => {
  const {problems} = await isolate(page,baseURL!)
  await page.goto('/account/home?tab=summary&token=fixture')
  const link = page.getByRole('link',{name:'登录后查看个人主页'})
  await expect(link).toBeVisible()
  expect(new URL((await link.getAttribute('href'))!,baseURL).searchParams.get('redirect')).toBe('/account/home?tab=summary')
  await link.click()
  await expect(page.getByRole('heading',{level:1,name:'登录'})).toBeVisible()
  await page.goto('/account/home')
  await page.getByRole('button',{name:'返回',exact:true}).click()
  await expect(page).toHaveURL(/\/account$/)
  expect(problems).toEqual([])
})

test('我的紧凑卡进主页，复制编号、上传编辑、保存回读及设置入口', async ({page,baseURL}) => {
  const {problems,saved,uploads} = await isolate(page,baseURL!,{signIn:true,iconKey:'lv7'})
  await page.context().grantPermissions(['clipboard-read','clipboard-write'])
  await page.setViewportSize({width:320,height:720})
  await page.goto('/account')
  const head = page.getByRole('region',{name:'账号',exact:true})
  await expect(head.locator('img')).toHaveAttribute('src',siteLogo)
  await expect(head.locator('.portrait')).toHaveAttribute('data-media-state','ready')
  await expect(head.getByRole('link',{name:'隔离测试用户'})).toHaveAttribute('href','/account/home')
  await expect(head).toHaveAttribute('data-tier-tone','3')
  await expect(head.getByText('本级会员',{exact:true})).toHaveCount(0)
  const tierCard = page.getByRole('region',{name:'会员等级',exact:true})
  await expect(tierCard.getByText('本级会员',{exact:true})).toHaveCount(1)
  await expect(tierCard.locator('.membership-badge use')).toHaveAttribute('href','/static/membership-icons.svg#lv7')
  await head.getByRole('button',{name:'复制 UID'}).click()
  await expect(head.getByRole('status')).toHaveText('UID 已复制')
  expect(await page.evaluate(()=>navigator.clipboard.readText())).toBe('800123')
  await expect(page).toHaveURL(/\/account$/)
  expect((await head.boundingBox())!.height).toBeLessThan(140)
  await head.getByRole('link',{name:'隔离测试用户'}).click()
  await expect(page.getByRole('heading',{level:1,name:'个人主页'})).toBeVisible()
  const identity = page.getByRole('region',{name:'账号身份'})
  await expect(page.getByRole('link',{name:'打手工作台'})).toHaveAttribute('href','/work/player')
  await identity.getByRole('button',{name:'复制 UID'}).click()
  await expect(identity.getByRole('status')).toHaveText('UID 已复制')
  expect(await page.evaluate(()=>navigator.clipboard.readText())).toBe('800123')
  await expect(page.getByRole('progressbar',{name:'会员升级进度'})).toHaveAttribute('value','50')
  await expect(page.getByText('9.5 折')).toBeVisible()
  await expect(page.getByText('¥50.00',{exact:true})).toBeVisible()
  await expect(identity.locator('.membership-badge use')).toHaveAttribute('href','/static/membership-icons.svg#lv7')
  await expect(identity.locator('.membership-badge')).toHaveAttribute('width','22')
  await expect(page.getByText('本级会员',{exact:true})).toHaveCount(1)
  await page.reload()
  await expect(page).toHaveURL(/\/account\/home$/)
  await expect(identity.getByRole('heading',{name:'隔离测试用户'})).toBeVisible()
  await expect(page.getByRole('progressbar',{name:'会员升级进度'})).toHaveAttribute('value','50')
  await identity.getByRole('link',{name:'编辑资料'}).click()
  const avatarStage=page.getByRole('region',{name:'头像设置'})
  const tierBadge=avatarStage.locator('.membership-badge-inline')
  await expect(tierBadge).toHaveCSS('justify-self','center')
  const centerGap=await avatarStage.evaluate(el=>{
    const center=(node:HTMLElement)=>{
      let x=node.offsetWidth/2
      for(let item:HTMLElement|null=node;item;item=item.offsetParent as HTMLElement|null)x+=item.offsetLeft
      return x
    }
    const ring=el.querySelector<HTMLElement>('.avatar-ring')!
    const badge=el.querySelector<HTMLElement>('.membership-badge-inline')!
    return Math.abs(center(ring)-center(badge))
  })
  expect(centerGap).toBeLessThanOrEqual(1)
  await expect(page.getByLabel('更换头像')).toHaveAttribute('accept','image/jpeg,image/png,image/webp')
  await page.getByLabel('更换头像').setInputFiles({name:'fixture.png',mimeType:'image/png',buffer:image})
  await expect(page.getByRole('img',{name:'当前头像'})).toHaveAttribute('src',uploadedAvatar)
  expect(saved).toEqual([])
  await page.getByRole('textbox',{name:'昵称'}).fill('  已修改昵称  ')
  await page.getByRole('button',{name:'保存资料'}).click()
  await expect(page.getByText('头像/昵称修改已提交，等待客服或管理员审核')).toBeVisible()
  await expect(page.getByText('已修改昵称',{exact:true})).toBeVisible()
  expect(uploads).toEqual([expect.stringMatching(/^multipart\/form-data; boundary=/)])
  expect(saved).toEqual([{nickname:'已修改昵称',avatar:uploadedAvatar}])
  await page.getByRole('button',{name:'返回',exact:true}).click()
  await expect(identity.getByRole('heading',{name:'隔离测试用户'})).toBeVisible()
  await expect(identity.locator('img')).not.toHaveAttribute('src',uploadedAvatar)
  await page.getByRole('link',{name:'会员中心'}).click()
  await expect(page).toHaveURL(/\/account\/membership$/)
  await page.goto('/account')
  await page.getByRole('link',{name:'设置',exact:true}).click()
  await page.getByRole('navigation',{name:'账号与安全'}).getByRole('link',{name:'编辑资料'}).click()
  await expect(page.getByRole('textbox',{name:'昵称'})).toHaveValue('隔离测试用户')
  await expect(page.getByText('已修改昵称',{exact:true})).toBeVisible()
  expect(problems).toEqual([])
})

test('配置自定义等级图和尺寸，图标与等级名称在两个入口相邻', async ({page,baseURL}) => {
  const {problems} = await isolate(page,baseURL!,{signIn:true,iconUrl:customBadge,iconSize:40})
  await page.setViewportSize({width:320,height:720})
  for (const path of ['/account','/account/home']) {
    await page.goto(path)
    const tier = page.locator('.account-tier-name')
    const badge = tier.locator('img')
    await expect(tier).toHaveText('本级会员')
    await expect(badge).toHaveAttribute('src',customBadge)
    await expect(badge).toHaveAttribute('width','40')
    await expect.poll(()=>badge.evaluate((el:HTMLImageElement)=>el.naturalWidth)).toBe(1)
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)
  }
  expect(problems).toEqual([])
})

test('聊天与订单共用回退：实际头像保留，坏头像用站标，坏站标用包内资源', async ({page,baseURL}) => {
  const {problems} = await isolate(page,baseURL!,{signIn:true})
  await page.goto('/messages')
  for (const [name,url] of [['测试会话',siteLogo],['实际头像',storedAvatar],['损坏头像',siteLogo]] as const) {
    const avatar=page.getByRole('link',{name:new RegExp(name)}).locator('.avatar')
    await expect(avatar.locator('img')).toHaveAttribute('src',url)
    await expect(avatar).toHaveAttribute('data-media-state','ready')
  }
  await page.route('**'+siteLogo, route=>route.fulfill({status:404,body:''}))
  await page.goto('/orders')
  const order=page.getByRole('link',{name:/测试订单/})
  await expect(order.getByRole('img',{name:'认证打手'})).toHaveCount(0) // 仅有历史接单人昵称，不证明当前资格。
  const avatar=order.locator('.small-avatar')
  await expect(avatar.locator('img')).toHaveAttribute('src',defaultAvatar)
  await expect(avatar).toHaveAttribute('data-media-state','ready')
  expect(problems).toEqual([])
})

test('同一浏览器不同站点不复用私有头像或运营站标', async ({page,baseURL}) => {
  const alias=new URL(baseURL!)
  alias.hostname='localhost'
  const {problems,assetRequests} = await isolate(page,baseURL!,{signIn:true,avatar:storedAvatar,alias:alias.origin})
  await page.goto('/account/home')
  await expect(page.getByRole('region',{name:'账号身份'}).locator('img')).toHaveAttribute('src',storedAvatar)
  await page.goto(alias.origin+'/account')
  const head=page.getByRole('region',{name:'账号',exact:true})
  await expect(head.getByRole('link',{name:'登录账号'})).toBeVisible()
  await expect(head.locator('img')).toHaveAttribute('src',otherLogo)
  await expect(head.locator('.portrait')).toHaveAttribute('data-media-state','ready')
  expect(assetRequests).not.toContain(alias.origin+storedAvatar)
  expect(assetRequests).not.toContain(alias.origin+siteLogo)
  expect(problems).toEqual([])
})

for (const [theme,width,height,motion] of [
  ['default',320,720,'no-preference'], ['dark',390,844,'reduce'], ['neumorphism',844,390,'no-preference'],
] as const) {
  test('个人主页八阶铭牌：'+theme+' '+width+' '+motion, async ({page,baseURL}) => {
    const {problems} = await isolate(page,baseURL!,{signIn:true,theme,rank:8})
    await page.setViewportSize({width,height})
    await page.emulateMedia({reducedMotion:motion})
    await page.goto('/account/home')
    await expect(page.locator('html')).toHaveAttribute('data-theme',theme)
    const identity=page.getByRole('region',{name:'账号身份'}),card=page.getByRole('region',{name:'等级权益'})
    await expect(identity).toHaveAttribute('data-tier-tone','8')
    await expect(identity.getByText('曜黑流金')).toBeVisible()
    await expect(identity.locator('.membership-badge use')).toHaveAttribute('href','/static/membership-icons.svg#lv8')
    expect(await identity.locator('.account-tier-avatar').evaluate(el=>getComputedStyle(el).boxShadow)).not.toBe('none')
    await expect(card.getByText('已达最高等级')).toBeVisible()
    await expect(card.getByRole('progressbar')).toHaveCount(0)
    const animation=await identity.locator('.cover').evaluate(el=>getComputedStyle(el,'::after').animationName)
    if (motion==='reduce') expect(animation).toBe('none')
    else expect(animation).toMatch(/^cover-sweep(?:-|$)/)
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width)
    const link=await card.getByRole('link',{name:'会员中心'}).boundingBox()
    expect(link?.height).toBeGreaterThanOrEqual(44)
    expect(problems).toEqual([])
  })
}


test('公开用户主页支持无凭证冷开和刷新，只展示公开等级、站标、评价数与加入日期', async ({page,baseURL}) => {
  const {problems,publicReads,privateReads} = await isolate(page,baseURL!)
  await page.setViewportSize({width:320,height:720})
  await page.goto('/users/9007199254740993')
  const identity = page.getByRole('region',{name:'账号身份'})
  for (let i=0;i<2;i++) {
    await expect(identity.getByRole('heading',{name:'公开会员昵称'})).toBeVisible()
    await expect(identity.getByText('公开等级')).toBeVisible()
    await expect(identity.getByRole('img',{name:'认证打手'})).toBeVisible()
    await expect(identity.locator('.membership-badge')).toHaveAttribute('width','28')
    await expect(page.getByRole('region',{name:'打手名片'}).getByRole('link',{name:/认证打手/})).toHaveAttribute('href','/players/117')
    await expect(identity.locator('.avatar img')).toHaveAttribute('src',siteLogo)
    await expect(identity.getByRole('button',{name:'复制 UID'})).toHaveText('UID 9007199254740993')
    await expect(identity.getByText('公开评价')).toBeVisible()
    await expect(identity.locator('time')).toHaveAttribute('datetime','2025-11-24')
    await expect(page.getByRole('link',{name:'编辑资料'})).toHaveCount(0)
    await expect(page.getByRole('progressbar')).toHaveCount(0)
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)
    if (!i) await page.reload()
  }
  await page.goto('/users/711')
  await expect(page.getByRole('alert')).toContainText('用户不存在或已不可用')
  await expect(identity).toHaveCount(0)
  expect(privateReads).toEqual([])
  expect(publicReads).toEqual(['9007199254740993','9007199254740993','711'])
  expect(problems).toEqual([])
})

test('仅本人可通过对应公开链接查看编辑入口和私有升级进度', async ({page,baseURL}) => {
  const {problems,privateReads} = await isolate(page,baseURL!,{signIn:true})
  await page.goto('/users/9007199254740993')
  await expect(page.getByRole('heading',{name:'公开会员昵称'})).toBeVisible()
  await expect.poll(()=>privateReads.includes('/api/user/profile')).toBe(true)
  await expect(page.getByRole('link',{name:'编辑资料'})).toHaveCount(0)
  await expect(page.getByRole('progressbar')).toHaveCount(0)
  expect(privateReads).not.toContain('/api/user/membership')
  await page.goto('/users/800123')
  await expect(page.getByRole('link',{name:'编辑资料'})).toHaveAttribute('href','/account/profile')
  await expect(page.getByRole('progressbar',{name:'会员升级进度'})).toHaveAttribute('value','50')
  expect(problems).toEqual([])
})
