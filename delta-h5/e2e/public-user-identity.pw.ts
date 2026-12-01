import { expect, type Page } from '@playwright/test'
import { fixtureApi, test } from './apiFixture'

const logo = '/file/tenant-logo.png'
const broken = '/file/broken.png'
const custom = '/file/uploads/default-avatar.png'
const placeholder = '/static/images/delta-default-avatar.png'
const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII=', 'base64')

async function mockMedia(page: Page, paths: Record<string, boolean>) {
  const requested: string[] = []
  await page.route(url => url.pathname.startsWith('/file/') || Object.hasOwn(paths, url.pathname), route => {
    const path = new URL(route.request().url()).pathname
    requested.push(path)
    return paths[path] ? route.fulfill({ contentType: 'image/png', body: png }) : route.fulfill({ status: 404 })
  })
  return requested
}

test('公开与已迁移历史评价可到达作者主页，匿名、游客和未知状态不展示身份', async ({page}) => {
  const requests = await mockMedia(page, { [logo]: true, [custom]: true })
  const authorId = '9007199254740993'
  const historicalAuthorId = '51'
  const badge = { name:'会员测试等级', rank:2, iconKey:'lv2' }
  let homeRead = 0
  await fixtureApi(page, route => {
    const path = new URL(route.request().url()).pathname
    const ok = (data: unknown) => route.fulfill({ json:{ code:200, data } })
    if (path === '/api/system/config/site') return ok({ site_logo:logo })
    if (path === '/api/app/players/74') return ok({ id:74, nickname:'测试打手' })
    if (path === '/api/app/players/74/reviews') return ok({ pages:1, records:[
      { id:1, userId:authorId, userNickname:'公开评价者', userAvatar:custom, anonymous:false, customerMembership:badge, content:'公开评价内容' },
      { id:2, userId:2, userNickname:'不应出现的作者', userAvatar:'/file/hidden.png', anonymous:true, customerMembership:badge, content:'匿名评价内容' },
      { id:3, userId:3, userNickname:'游客作者', userAvatar:'/file/guest.png', anonymous:false, isGuest:1, content:'游客评价内容' },
      { id:4, userId:historicalAuthorId, userNickname:'历史用户 139****1234', anonymous:0, customerMembership:{name:'历史会员',rank:1}, content:'历史评价内容' },
      { id:5, playerId:74, userNickname:'没有公开用户编号', anonymous:false, content:'没有用户 ID' },
      { id:6, userId:6, userNickname:'状态未知的作者', userAvatar:'/file/unknown.png', content:'状态未知评价内容' },
      { id:7, userId:7, userNickname:'数字匿名作者', userAvatar:'/file/numeric-hidden.png', anonymous:1, customerMembership:badge, content:'数字匿名评价内容' },
    ] })
    if (path === '/api/app/users/'+authorId+'/home') {
      expect(route.request().headers().authorization).toBeUndefined()
      homeRead++
      return ok({ id:authorId, nickname:'已到达公开主页' })
    }
    if (path === '/api/app/users/'+historicalAuthorId+'/home') return ok({id:historicalAuthorId,nickname:'历史评价作者主页'})
    return ok([])
  })
  await page.goto('/players/74')
  const reviews = page.getByRole('region', { name:'服务评价' })
  const author = reviews.getByRole('link', { name:'公开评价者',exact:true })
  await expect(author).toHaveAttribute('href', '/users/'+authorId)
  await expect(reviews.getByText('会员测试等级')).toHaveCount(1)
  await expect(reviews.getByText('匿名用户', {exact:true})).toHaveCount(4)
  for (const text of ['匿名评价内容','游客评价内容','状态未知评价内容','数字匿名评价内容']) {
    const entry = reviews.getByRole('article').filter({has:page.getByText(text,{exact:true})})
    await expect(entry.getByText('匿名用户',{exact:true})).toBeVisible()
    await expect(entry.getByRole('link')).toHaveCount(0)
    await expect(entry.getByText('会员测试等级')).toHaveCount(0)
    await expect(entry.locator('img')).toHaveAttribute('src',logo)
  }
  const portrait = reviews.getByRole('link',{name:'查看公开评价者的主页'})
  await expect(portrait).toHaveAttribute('href', '/users/'+authorId)
  await expect(reviews.getByRole('link')).toHaveCount(4)
  await expect(reviews.getByText(/不应出现的作者|游客作者|状态未知的作者|数字匿名作者/)).toHaveCount(0)
  const history = reviews.getByRole('article').filter({hasText:'历史评价内容'})
  const historyName = history.getByRole('link',{name:'历史用户 139****1234',exact:true})
  await expect(historyName).toHaveAttribute('href','/users/'+historicalAuthorId)
  await expect(history.getByRole('link',{name:'查看历史用户 139****1234的主页'})).toHaveAttribute('href','/users/'+historicalAuthorId)
  await expect(history.getByText('历史会员',{exact:true})).toBeVisible()
  await expect(history.locator('img')).toHaveAttribute('src',logo)
  const publicReview = reviews.getByRole('article').filter({hasText:'公开评价内容'})
  await expect(publicReview.locator('img')).toHaveAttribute('src', custom)
  await expect(publicReview.locator('[data-media-state]')).toHaveAttribute('data-media-state','ready')
  for (const pathname of ['/file/hidden.png','/file/guest.png','/file/unknown.png','/file/numeric-hidden.png'])
    expect(requests).not.toContain(pathname)
  expect(homeRead).toBe(0)
  for (let step = 0; step < 25 && !await author.evaluate(el=>el===document.activeElement); step++) await page.keyboard.press('Tab')
  await expect(author).toBeFocused()
  await page.keyboard.press('Enter')
  await expect(page).toHaveURL('/users/'+authorId)
  await expect(page.getByRole('heading',{name:'已到达公开主页'})).toBeVisible()
  expect(homeRead).toBe(1)
  await page.goBack()
  await expect(author).toBeVisible()
  await portrait.click()
  await expect(page).toHaveURL('/users/'+authorId)
  await page.goBack()
  await historyName.click()
  await expect(page).toHaveURL('/users/'+historicalAuthorId)
  await expect(page.getByRole('heading',{name:'历史评价作者主页'})).toBeVisible()
})

test('商品评价的公开作者也可点击到对应主页', async ({page}) => {
  await fixtureApi(page, route => {
    const path = new URL(route.request().url()).pathname
    const data = path === '/api/app/product/74' ? {product:{id:74,name:'评价测试商品',price:10}}
      : path === '/api/order/review/product/74' ? {pages:1,records:[{id:1,userId:'51',userNickname:'商品评价者',anonymous:false,content:'商品评价内容'}]}
      : path === '/api/app/users/51/home' ? {id:'51',nickname:'商品评价者主页'} : []
    return route.fulfill({json:{code:200,data}})
  })
  await page.goto('/products/74')
  await page.getByRole('region',{name:'服务评价'}).getByRole('link',{name:'商品评价者',exact:true}).click()
  await expect(page).toHaveURL('/users/51')
  await expect(page.getByRole('heading',{name:'商品评价者主页'})).toBeVisible()
})

test('新旧内置头像优先使用当前租户 logo，同名上传图和外站图不被替换', async ({ page, baseURL }) => {
  const candidates = [placeholder, '/static/images/default-avatar.png', '/images/default-avatar.png']
  const external = 'https://fixture.example/images/default-avatar.png'
  const assets = await mockMedia(page, { [logo]:true, [custom]:true, ...Object.fromEntries(candidates.map(path => [path,true])) })
  await page.route(external, route => route.fulfill({contentType:'image/png',body:png}))
  const rows = [
    ...candidates.map((path,i) => ({nickname:'内置 '+i,avatar:baseURL+path+'?v=1#old'})),
    {nickname:'无头像'}, {nickname:'非安全头像',avatar:'javascript:void(0)'},
    {nickname:'自定义同名图',avatar:custom}, {nickname:'外部同名图',avatar:external},
  ]
  await fixtureApi(page, route => {
    const path = new URL(route.request().url()).pathname
    const data = path === '/api/system/config/site' ? {site_logo:logo}
      : path === '/api/app/display/spend-ranking' ? {enabled:true,items:rows} : []
    return route.fulfill({json:{code:200,data}})
  })
  await page.goto('/display')
  const rank = page.getByRole('list',{name:'消费排名'})
  for (const [i, row] of rows.entries()) {
    const entry = rank.getByRole('listitem').filter({hasText:row.nickname})
    await expect(entry.locator('img')).toHaveAttribute('src', i < 5 ? logo : i === 5 ? custom : external)
    await expect(entry.locator('[data-media-state]')).toHaveAttribute('data-media-state','ready')
  }
  for (const path of candidates) expect(assets).not.toContain(path)
})

test('头像与 logo 解码失败后只尝试一次，各自回退至占位', async ({page}) => {
  const assets = await mockMedia(page, { [broken]:false, [logo]:false })
  await fixtureApi(page, route => {
    const path = new URL(route.request().url()).pathname
    const data = path === '/api/system/config/site' ? {site_logo:logo}
      : path === '/api/app/display/spend-ranking' ? {enabled:true,items:[{nickname:'坏图用户',avatar:broken}]} : []
    return route.fulfill({json:{code:200,data}})
  })
  await page.goto('/display')
  const entry = page.getByRole('listitem').filter({hasText:'坏图用户'})
  await expect(entry.locator('img')).toHaveAttribute('src', placeholder)
  await expect(entry.locator('[data-media-state]')).toHaveAttribute('data-media-state','ready')
  expect(assets.filter(path=>path===broken)).toEqual([broken])
  expect(assets.filter(path=>path===logo)).toEqual([logo])
})

test('排行公开档和匿名档分开，关闭排行不会残留公开同意', async ({page}) => {
  await page.addInitScript(() => localStorage.setItem('delta-h5:session:'+location.host+':user','fixture-user'))
  let privacy = {spendRankVisible:true,spendRankPublicProfile:false,purchaseFeedConsent:false}
  let calls = 0
  await fixtureApi(page, route => {
    const path = new URL(route.request().url()).pathname
    const ok = (data:unknown) => route.fulfill({json:{code:200,data}})
    if (path === '/api/user/display/privacy') {
      if (route.request().method()==='PUT') { privacy = route.request().postDataJSON(); calls++ }
      return ok(privacy)
    }
    if (path === '/api/app/display/spend-ranking') return ok({enabled:true,items:[
      {nickname:'公开排行用户',userId:'91',anonymous:false,customerMembership:{name:'公开等级',rank:2}},
      {nickname:'脱**',userId:'92',anonymous:true}, {nickname:'旧**',userId:'93'},
    ]})
    return ok([])
  })
  await page.goto('/display')
  const rank = page.getByRole('list',{name:'消费排名'})
  await expect(rank.getByRole('link',{name:'公开排行用户',exact:true})).toHaveAttribute('href','/users/91')
  await expect(rank.getByRole('link',{name:'查看公开排行用户的主页'})).toHaveAttribute('href','/users/91')
  await expect(rank.getByRole('link')).toHaveCount(2)
  await expect(rank.getByText('脱**',{exact:true})).toBeVisible()
  const option = page.getByRole('checkbox',{name:'在消费排行公开昵称与主页'})
  await expect(option).not.toBeChecked()
  await option.check()
  await page.getByRole('button',{name:'保存展示设置'}).click()
  await expect.poll(()=>calls).toBe(1)
  expect(privacy.spendRankPublicProfile).toBe(true)
  await page.getByRole('checkbox',{name:'在消费排行展示脱敏昵称和月净消费'}).uncheck()
  await expect(option).toBeDisabled()
  await expect(option).not.toBeChecked()
  await page.getByRole('button',{name:'保存展示设置'}).click()
  await expect.poll(()=>calls).toBe(2)
  expect(privacy).toEqual({spendRankVisible:false,spendRankPublicProfile:false,purchaseFeedConsent:false})
})

test('打手会话和订单保留原链接，只用公开买家 ID 新增独立链接', async ({page}) => {
  await page.addInitScript(() => localStorage.setItem('delta-h5:session:'+location.host+':player','fixture-player'))
  const room = {id:17,targetType:'USER',targetId:'1000000091',targetUserId:'91',targetName:'下单用户甲',status:'ACTIVE'}
  const order = {id:18,playerId:72,userId:'91',userNickname:'下单用户甲',status:'ACCEPTED',productName:'已接服务'}
  await page.routeWebSocket('**/ws/chat*', () => {})
  await fixtureApi(page, route => {
    const path = new URL(route.request().url()).pathname
    const ok = (data:unknown) => route.fulfill({json:{code:200,data}})
    if (path === '/api/common/chat/session/list') return ok([
      room,{id:19,targetType:'USER',targetId:'1000000092',targetName:'游客会话'},
      {id:20,targetType:'CS',targetId:'3000000093',targetUserId:'93',targetName:'员工会话'},
    ])
    if (path === '/api/common/chat/session/17') return ok(room)
    if (path === '/api/common/chat/message/list') return ok({records:[],pages:1})
    if (path === '/api/player/profile') return ok({id:72,status:'ACTIVE'})
    if (path === '/api/player/work/my') return ok({records:[order,{id:19,playerId:72,productName:'无公开买家'}],pages:1})
    if (path === '/api/player/work/18') return ok(order)
    return ok([])
  })
  await page.goto('/work/player/messages')
  await expect(page.locator('main a[href^="/users/"]')).toHaveCount(1)
  await expect(page.getByRole('link',{name:'查看下单用户甲的主页'})).toHaveAttribute('href','/users/91')
  await expect(page.locator('main a a')).toHaveCount(0)
  await page.getByRole('link',{name:/下单用户甲.*暂无消息/}).click()
  await expect(page).toHaveURL('/work/player/messages/17')
  await expect(page.getByRole('link',{name:'下单用户甲'})).toHaveAttribute('href','/users/91')
  await page.goto('/work/player/orders')
  await expect(page.getByRole('link',{name:'查看下单用户主页'})).toHaveAttribute('href','/users/91')
  await expect(page.locator('main a a')).toHaveCount(0)
  await page.getByRole('link',{name:/已接服务/}).click()
  await expect(page).toHaveURL('/work/player/orders/18')
  await expect(page.getByRole('link',{name:/下单用户：/})).toHaveAttribute('href','/users/91')
})

for (const anonymous of [false,true]) test(`提交评价${anonymous?'勾选匿名':'默认公开'}`, async ({page}) => {
  if (anonymous) {
    await page.setViewportSize({width:667,height:375})
    await page.emulateMedia({colorScheme:'dark',reducedMotion:'reduce'})
  } else {
    await page.setViewportSize({width:375,height:667})
  }
  await page.addInitScript(() => localStorage.setItem('delta-h5:session:'+location.host+':user','fixture-user'))
  const submissions: unknown[] = []
  await fixtureApi(page, route => {
    const path = new URL(route.request().url()).pathname
    const ok = (data:unknown) => route.fulfill({json:{code:200,data}})
    if (path === '/api/order/11') return ok({id:11,status:submissions.length?'REVIEWED':'CONFIRMED',productName:'确认订单'})
    if (path === '/api/order/review' && route.request().method() === 'POST') {
      submissions.push(route.request().postDataJSON())
      return ok(null)
    }
    return ok([])
  })
  if (anonymous) await page.route('**/api/system/config/theme',route=>route.fulfill({
    json:{code:200,data:{id:'dark',userSwitchEnabled:'false'}},
  }))
  await page.goto('/reviews/new?orderId=11')
  if (anonymous) await expect(page.locator('html')).toHaveAttribute('data-theme','dark')
  const option = page.getByRole('checkbox',{name:'匿名发布'})
  await expect(option).not.toBeChecked()
  await expect(option).toHaveAccessibleDescription('勾选后，不显示你的昵称、头像、会员等级或主页链接。')
  await expect(page.getByText('勾选后，不显示你的昵称、头像、会员等级或主页链接。')).toBeVisible()
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth)).toBe(true)
  if (anonymous) {
    await option.focus()
    await page.keyboard.press('Space')
    await expect(option).toBeChecked()
  }
  await page.getByLabel('评价内容').fill('测试评价')
  await page.getByRole('button',{name:'提交评价'}).click()
  await expect(page).toHaveURL('/orders/11')
  expect(submissions).toEqual([{orderId:'11',rating:5,content:'测试评价',images:'',anonymous}])
})
