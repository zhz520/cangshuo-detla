import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect,type Page,type Route } from '@playwright/test'
import { fixtureApi,test } from './apiFixture'

test('legacy chat uses the user scope, reads older messages safely and marks read only on request', async ({ page }) => {
  const calls: { path: string; method: string; role: string | null; token: string | undefined }[] = []
  await page.addInitScript(() => {
    localStorage.setItem('delta-h5:session:'+location.host+':user','user-fixture')
    localStorage.setItem('delta-h5:session:'+location.host+':player','player-fixture')
  })
  await page.route('**/api/common/chat/**', async route => {
    const url = new URL(route.request().url()), token = route.request().headers().authorization
    calls.push({ path:url.pathname, method:route.request().method(), role:url.searchParams.get('chatRole'), token })
    if (url.pathname.endsWith('/session/list')) return ok(route, [{ id:7,targetName:'测试客服',unreadCount:2 }])
    if (url.pathname.endsWith('/session/7')) return ok(route, { id:7,targetName:'测试客服' })
    if (url.pathname.endsWith('/message/list') && url.searchParams.get('sessionId') === '7')
      return ok(route, { records:[{ id:url.searchParams.get('pageNum'),senderType:'CS',type:'TEXT',content:url.searchParams.get('pageNum') === '1' ? '<img onerror="window.bad=true">' : '较早消息' }],pages:2 })
    if (url.pathname.endsWith('/message/read')) return ok(route, 2)
    return route.fulfill({ status:403,json:{ code:403,msg:'无权限查看该会话' } })
  })
  await page.goto('/#/pages/chat/list')
  await page.getByRole('link', { name:/测试客服/ }).click()
  await expect(page).toHaveURL(/\/messages\/7$/)
  await expect(page.getByText('<img onerror="window.bad=true">', { exact:true })).toBeVisible()
  await expect(page.locator('[onerror]')).toHaveCount(0)
  await page.getByRole('button', { name:'加载更早消息' }).click()
  await expect(page.getByText('较早消息')).toBeVisible()
  expect(calls.filter(c => c.method === 'POST')).toHaveLength(0)
  await page.getByRole('button', { name:'标为已读' }).click()
  await expect(page.getByRole('main').getByRole('status')).toHaveText('已标记为已读')
  expect(calls.filter(c => c.method === 'POST')).toHaveLength(1)
  await page.goto('/#/pages/chat/room?sessionId=8&name=假冒客服&chatRole=PLAYER')
  await expect(page).toHaveURL(/\/messages\/8$/)
  await expect(page.getByRole('alert')).toContainText('无权限查看该会话')
  expect(calls.at(-1)?.path).toBe('/api/common/chat/session/8')
  expect(calls.every(c => c.role === 'USER' && c.token === 'Bearer user-fixture')).toBe(true)
})

const product = { id: 12, name: '护航服务', price: 49, serviceContent: '双人协作', detail: '<p>提前联系</p><img src="/file/details.png" alt="须知图片" onerror="window.bad=true"><script>window.bad=true</script>' }
const ok = (route: Route, data: unknown) => route.fulfill({ json: { code:200, data } })
const path = (route: Route) => new URL(route.request().url()).pathname
test('recharge verifies current package and account before starting QR; only ledger reports credited balance', async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem('delta-h5:session:'+location.host+':user','fixture'))
  let reads = 0, writes = 0, delivered = false
  await fixtureApi(page,route => {
    const p = path(route)
    if (p.endsWith('/system/recharge-packages')) return ok(route, [{ id:'starter-5', name:'入门套餐', amount:++reads === 1 ? '5.00' : '6.00', bonus:'1.00',enabled:true }])
    if (p.endsWith('/system/config/site')) return ok(route, { wx_pay_enabled:'true',wx_pay_official_enabled:'true' })
    expect(route.request().headers().authorization).toBe('Bearer fixture')
    if (p.endsWith('/pay/recharge/official/starter-5') && route.request().method() === 'POST') {
      writes++
      return ok(route, { authorizeUrl:'https://open.weixin.qq.com/connect/oauth2/authorize?foo=bar#wechat_redirect',paymentNo:'P0000000000001' })
    }
    if (p.endsWith('/user/wallet')) return ok(route, { balance:delivered ? '10.00' : '3.00' })
    if (p.endsWith('/pay/transactions')) return ok(route, { records:delivered ? [{ id:8, type:'RECHARGE', amount:7 }] : [], pages:1 })
    return route.fulfill({ json:{ code:404,msg:'未配置测试接口' },status:404 })
  })
  await page.goto('/#/pages/wallet/recharge')
  await page.getByRole('radio', { name:/入门套餐/ }).check()
  await page.getByRole('button', { name:'立即微信充值' }).click()
  await expect(page.getByRole('alert')).toContainText('套餐金额或赠送余额已变化')
  expect(writes).toBe(0)
  await expect(page.getByRole('button',{name:'立即微信充值'})).toBeDisabled()
  await page.getByRole('radio',{name:/入门套餐/}).check()
  await page.getByRole('button', { name:'立即微信充值' }).click()
  await expect(page.getByRole('img', { name:'微信充值二维码' })).toBeVisible()
  expect(writes).toBe(1)
  await page.getByRole('link', { name:'查看余额与流水' }).click()
  await expect(page.getByText('¥3.00',{exact:true})).toBeVisible()
  await expect(page.getByText('充值是否到账以余额和交易流水为准。')).toBeVisible()
  await expect(page.getByText('充值成功',{exact:true})).toHaveCount(0)
  delivered = true
  await page.getByRole('button', { name:'刷新余额与流水' }).click()
  await expect(page.getByText('¥10.00',{exact:true})).toBeVisible()
  await expect(page.getByText('余额充值',{exact:true})).toBeVisible()
})
test('account security WeChat takeover stays scoped to the logged-in account and requires explicit confirmation', async ({ page }) => {
  const ticket = 'a'.repeat(32), bindTicket = 'b'.repeat(32), confirmation = 'c'.repeat(32)
  let confirmationPosts = 0
  await page.addInitScript(() => {
    localStorage.setItem('delta-h5:session:'+location.host+':user','old-user-token')
    localStorage.setItem('delta-h5:session:'+location.host+':player','player-fixture')
  })
  await page.route('**/api/user/auth/**', route => {
    const p = path(route)
    if (p.endsWith('/captcha')) return ok(route, { captchaId:'captcha-fixture', image:'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII=' })
    if (p.endsWith('/security')) {
      expect(route.request().headers().authorization).toBe('Bearer fresh-user-token')
      return ok(route, { phone:'138****0000', phoneBound:true, wechatBound:true, wechatAvailable:true })
    }
    expect(route.request().headers().authorization).toBe('Bearer old-user-token')
    if (p.endsWith('/bind/complete')) {
      expect(route.request().postDataJSON()).toEqual({ ticket })
      return ok(route, { bindTicket, maskedPhone:'138****0000' })
    }
    if (p.endsWith('/phone/code')) return ok(route, { requestId:'proof-request' })
    if (p.endsWith('/phone/complete')) {
      expect(route.request().postDataJSON()).toMatchObject({ ticket:bindTicket, code:'123456' })
      return ok(route, { confirmationTicket:confirmation })
    }
    if (p.endsWith('/phone/confirm')) {
      expect(route.request().postDataJSON()).toEqual({ ticket:confirmation })
      confirmationPosts++
      return ok(route, { token:'fresh-user-token' })
    }
    return route.fulfill({ json:{ code:404,msg:'未配置测试接口' },status:404 })
  })
  await page.goto('/#/pages/mine/security?wechat_ticket='+ticket)
  await expect(page).toHaveURL(/\/login\/bind-phone$/)
  await expect(page.getByText('请验证当前账号已绑定的手机号 138****0000')).toBeVisible()
  await page.getByRole('textbox', { name:'手机号' }).fill('13800000000')
  await page.getByRole('textbox', { name:'图形验证码' }).fill('123456')
  await page.getByRole('button', { name:'获取验证码' }).click()
  await page.getByRole('textbox', { name:'短信验证码' }).fill('123456')
  await page.getByRole('button', { name:'验证并绑定' }).click()
  await expect(page.getByText(/只转移微信绑定/)).toBeVisible()
  expect(confirmationPosts).toBe(0)
  await page.getByRole('button', { name:'确认转移绑定' }).click()
  await expect(page).toHaveURL(/\/account\/security$/)
  await expect(page.getByRole('button', { name:'解绑微信' })).toBeVisible()
  expect(confirmationPosts).toBe(1)
  expect(await page.evaluate(() => localStorage.getItem('delta-h5:session:'+location.host+':player'))).toBe('player-fixture')
})

test('announcement stays public; private inbox uses user auth and does not mark read on a failed request', async ({ page }) => {
  let confirm = false, privateReads = 0
  await page.addInitScript(() => {
    localStorage.setItem('delta-h5:session:'+location.host+':user','fixture')
    localStorage.setItem('delta-h5:session:'+location.host+':player','player-fixture')
  })
  await fixtureApi(page,route => {
    const p = path(route)
    if (p.endsWith('/system/notice/active')) {
      expect(route.request().headers().authorization).toBeUndefined()
      return ok(route, [{ id:1, title:'公告示例', content:'<p>公开公告内容</p><script>window.bad=true</script>' }])
    }
    expect(route.request().headers().authorization).toBe('Bearer fixture')
    if (p.endsWith('/message/list')) {
      privateReads++
      return ok(route, { records:[{ id:9, title:'订单进度', isRead:0, bizType:'ORDER_STATUS', relatedId:12 }], pages:1 })
    }
    if (p.endsWith('/message/read/9') && route.request().method() === 'POST')
      return confirm ? ok(route, null) : route.fulfill({ json:{ code:503,msg:'标记暂未成功' },status:503 })
    return route.fulfill({ json:{ code:404,msg:'未配置测试接口' },status:404 })
  })
  await page.goto('/#/pages/message/index?section=announcements')
  await page.getByRole('button', { name:'公告示例', exact:true }).click()
  await expect(page.getByText('公开公告内容')).toBeVisible()
  expect(privateReads).toBe(0)
  await page.getByRole('dialog').getByRole('button',{name:'我知道了'}).click()
  await page.getByRole('link', { name:'系统通知' }).click()
  await expect(page.getByRole('link', { name:'查看订单' })).toHaveAttribute('href','/orders/12')
  await page.getByRole('button', { name:'标为已读',exact:true }).click()
  await expect(page.getByRole('alert')).toContainText('标记暂未成功')
  await expect(page.getByText('未读',{exact:true})).toBeVisible()
  confirm = true
  await page.getByRole('button', { name:'标为已读',exact:true }).click()
  await expect(page.getByText('未读',{exact:true})).toHaveCount(0)
})

test('checkout prefills no URL price, requires configured fields, and confirms a new server quote before sending one order', async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem('delta-h5:session:'+location.host+':user','fixture'))
  let quotes = 0
  const writes: unknown[] = []
  await fixtureApi(page,route => {
    const url = new URL(route.request().url()), p = url.pathname
    if (p.endsWith('/system/config/site')) return ok(route, { order_purchase_enabled:'true' })
    if (p.endsWith('/product/12')) return ok(route, { categoryId:8 })
    if (p.endsWith('/form-fields')) return ok(route, [{ id:1, fieldType:'TEXT', fieldLabel:'游戏账号', required:1 }])
    if (p.endsWith('/coupons/mine')) return ok(route, [])
    if (p.endsWith('/order/quote')) {
      expect(url.searchParams.get('productId')).toBe('12')
      return ok(route, { productId:12, productName:'护航服务', amount:++quotes === 1 ? '49.00' : '55.00' })
    }
    if (p.endsWith('/order') && route.request().method() === 'POST') {
      writes.push(route.request().postDataJSON()); return ok(route, { id:54, amount:'55.00', status:'PENDING_PAYMENT' })
    }
    if (p.endsWith('/order/54')) return ok(route, { id:54, productName:'护航服务', amount:'55.00', status:'PENDING_PAYMENT' })
    if (p.endsWith('/user/wallet')) return ok(route, { balance:0 })
    return route.fulfill({ json:{ code:404,msg:'未配置测试接口' },status:404 })
  })
  await page.goto('/#/pages/order/create?productId=12&amount=0.01')
  await expect(page).toHaveURL(/\/checkout\/12$/)
  await expect(page.getByText('应付金额 ¥49.00')).toBeVisible()
  await page.getByRole('button', { name:'提交订单' }).click()
  expect(quotes).toBe(1)
  await page.getByRole('textbox', { name:/游戏账号/ }).fill('test-account')
  await page.getByRole('button', { name:'提交订单' }).click()
  await expect(page.getByRole('alert')).toContainText('价格已变化')
  await expect(page.getByText('应付金额 ¥55.00')).toBeVisible()
  expect(writes).toEqual([])
  await page.getByRole('button', { name:'提交订单' }).click()
  await expect(page).toHaveURL(/\/orders\/54\/pay$/)
  expect(writes).toEqual([{ productId:'12', amount:'55.00', quantity:1, extraFields:{ 游戏账号:'test-account' } }])
})

test('a checkout POST with an unknown outcome is never retried; contact-only settings prevent any quote or write', async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem('delta-h5:session:'+location.host+':user','fixture'))
  let enabled = false, quotes = 0, commits = 0
  await fixtureApi(page,route => {
    const p = path(route)
    if (p.endsWith('/system/config/site')) return ok(route, {
      order_purchase_enabled: String(enabled), order_contact_purchase_enabled:'true',
      customer_service_mode:'external', customer_service_external_url:'https://service.example.com/chat',
    })
    if (p.endsWith('/product/12')) return ok(route, {})
    if (p.endsWith('/coupons/mine')) return ok(route, [])
    if (p.endsWith('/order/quote')) { quotes++; return ok(route, { productId:12, productName:'护航服务', amount:49 }) }
    if (p.endsWith('/order') && route.request().method() === 'POST') { commits++; return route.abort() }
    return route.fulfill({ json:{ code:404,msg:'未配置测试接口' },status:404 })
  })
  await page.goto('/checkout/12')
  await expect(page.getByRole('link', { name:'联系客服' })).toHaveAttribute('href','https://service.example.com/chat')
  await expect(page.getByRole('button', { name:'提交订单' })).toHaveCount(0)
  expect([quotes, commits]).toEqual([0,0])
  enabled = true
  await page.reload()
  await page.getByRole('button', { name:'提交订单' }).click()
  await expect(page.getByRole('alert')).toContainText('不要重复提交')
  await expect(page.getByRole('link', { name:'查我的订单' })).toHaveAttribute('href','/orders')
  await expect(page.getByRole('button', { name:'提交订单' })).toHaveCount(0)
  expect(commits).toBe(1)
})

async function publicRoutes(page: Page) {
  await fixtureApi(page,route => {
    if (path(route)==='/api/public/bootstrap') return ok(route,homeBootstrap({categories:[{id:8,name:'护航',hasChildren:false}],products:[product]}))
    if (path(route)==='/api/system/config/site') return ok(route,{})
    if (['/api/system/notice/active','/api/product/recommend/categories'].includes(path(route))) return ok(route,[])
    if (path(route)==='/api/app/display/purchase-feed') return ok(route,{enabled:false,items:[]})
    if (path(route).endsWith('/product/category/tree')) return ok(route, [{ id:8, name:'护航' }])
    if (path(route).endsWith('/product/list')) return ok(route, { records:[product] })
    if (path(route).endsWith('/app/product/12')) return ok(route, { product })
    return route.fulfill({ json: { code:404, msg:'未配置测试接口' }, status:404 })
  })
  await page.route('**/file/details.png', route => route.fulfill({ body: Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII=','base64'),contentType:'image/png' }))
}

test('first tab switch preserves document and bottom navigation; rich product description stays safe', async ({ page }) => {
  await publicRoutes(page)
  await page.goto('/')
  await expect(page.getByRole('heading', { name:'推荐服务' })).toBeVisible()
  await page.getByTestId('tabbar').evaluate(el => el.setAttribute('data-original-node','yes'))
  await page.evaluate(() => document.body.dataset.testDocument = 'unchanged')
  await page.getByTestId('tabbar').getByRole('link', { name:'分类' }).click()
  await expect(page).toHaveURL(/\/catalog$/)
  await expect(page.locator('body')).toHaveAttribute('data-test-document', 'unchanged')
  await expect(page.getByTestId('tabbar')).toHaveAttribute('data-original-node','yes')
  await page.getByRole('region', { name:'商品列表' }).getByRole('link', { name:/护航服务/ }).click()
  await expect(page.getByRole('heading', { name:'服务内容' })).toBeVisible()
  await expect(page.getByText('双人协作')).toBeVisible()
  await expect(page.getByRole('img', { name:'须知图片' })).toBeVisible()
  await expect(page.getByRole('img', { name:'须知图片' })).not.toHaveAttribute('onerror', /.+/)
  await expect(page.getByText('提前联系')).toBeVisible()
})

test('player next-page failure keeps first page and retry fetches same page', async ({ page }) => {
  await page.route('**/api/system/config/site', route => ok(route,{player_directory_enabled:'true'}))
  const reads: number[] = []
  await page.route('**/api/app/players/categories', route => ok(route,[]))
  await page.route('**/api/app/players?**', route => {
    const current = Number(new URL(route.request().url()).searchParams.get('pageNum'))
    reads.push(current)
    if (current === 2 && reads.filter(v=>v===2).length === 1)
      return route.fulfill({ status:503, json:{ code:503, msg:'暂时加载失败' } })
    return ok(route, { pages:2, records: current === 1
      ? Array.from({length:12},(_,i)=>({ id:i+1,nickname:'打手 '+(i+1) }))
      : [{ id:13, nickname:'打手 13' }] })
  })
  await page.route('**/api/app/players/1', route => ok(route, { id:1, nickname:'打手 1' }))
  await page.goto('/players')
  await expect(page.getByRole('link',{name:'打手 1 认证打手',exact:true})).toBeVisible()
  await page.getByRole('button',{name:'加载更多'}).scrollIntoViewIfNeeded()
  const retryList=page.getByRole('button',{name:'重试',exact:true})
  await expect(retryList).toBeVisible()
  await expect(page.getByRole('link',{name:'打手 1 认证打手',exact:true})).toHaveCount(1)
  await retryList.click()
  await expect(page.getByText('打手 13')).toBeVisible()
  await page.getByRole('link',{name:'打手 1 认证打手',exact:true}).click()
  await expect(page.getByRole('heading',{name:'打手 1'})).toBeVisible()
  await page.goBack()
  await expect(page.getByText('打手 13')).toHaveCount(1)
  expect(reads).toEqual([1,2,2])
})

test('existing official login callback exchanges its ticket once and clears it from address bar', async ({ page }) => {
  let exchanges=0,profiles=0
  await fixtureApi(page,r=>{
    const p=path(r),req=r.request()
    if(p==='/api/user/auth/wechat/exchange'){
      expect(req.method()).toBe('POST');expect(req.headers().authorization).toBeUndefined()
      expect(req.postDataJSON()).toEqual({ticket:'a'.repeat(32)})
      expect(page.url()).not.toContain('wechat_ticket')
      exchanges++;return ok(r,{token:'fixture-user-token'})
    }
    expect(req.method(),p).toBe('GET')
    if(p==='/api/system/config/site'){expect(req.headers().authorization).toBeUndefined();return ok(r,{})}
    expect(req.headers().authorization,p).toBe('Bearer fixture-user-token')
    if(p==='/api/user/profile'){profiles++;return ok(r,{id:36,nickname:'回调验收客户'})}
    if(p==='/api/user/membership')return ok(r,{enabled:false})
    if(p==='/api/user/wallet')return ok(r,{balance:'16.00'})
    if(p==='/api/player/apply/status')return ok(r,{registered:false})
    if(p==='/api/workbench/summary')return ok(r,{systemUnread:0,chatUnread:0})
    if(p==='/api/common/wechat/binding')return ok(r,{licensed:true,enabled:true,bound:true,templateReady:true})
    throw new Error('未声明回调读取 '+p)
  })
  await page.goto('/#/pages/login/index?redirect=/account&wechat_ticket='+'a'.repeat(32))
  const assertAccount=async()=>{
    await expect(page).toHaveURL(/\/account$/)
    const profile=page.getByRole('link',{name:'回调验收客户'})
    await expect(profile).toBeVisible();await expect(profile).toHaveAttribute('href','/account/home')
  }
  await assertAccount();const beforeReload=profiles
  await page.reload();await assertAccount()
  expect(profiles).toBeGreaterThan(beforeReload)
  await page.getByRole('link',{name:'设置',exact:true}).click()
  const notifications=page.getByRole('navigation',{name:'通知设置'}).getByRole('link',{name:'公众号通知'})
  await expect(notifications).toHaveAttribute('href','/account/wechat-notifications')
  await notifications.click();await expect(page.getByText('已绑定',{exact:true})).toBeVisible()
  expect(exchanges).toBe(1)
  await test.info().attach('callback-audit',{body:JSON.stringify({exchanges,profiles,beforeReload,notificationPage:new URL(page.url()).pathname}),contentType:'application/json'})
})

test('notification binding callback uses stored role token not query-injected role', async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem('delta-h5:session:'+location.host+':user','user-fixture')
    localStorage.setItem('delta-h5:session:'+location.host+':player','player-fixture')
    sessionStorage.setItem('delta-h5:notice-binding', JSON.stringify({role:'player',state:'b'.repeat(32),until:Date.now()+30000}))
  })
  let binding = 0
  await page.route('**/api/common/wechat/binding**', route => {
    expect(route.request().headers().authorization).toBe('Bearer player-fixture')
    if (route.request().method()==='POST') binding++
    return ok(route, { licensed:true, enabled:true, bound:true })
  })
  await page.goto('/?code=fixture&state='+'b'.repeat(32)+'#/pages/wechat/binding?role=cs')
  await expect(page.getByText('已绑定',{exact:true})).toBeVisible()
  await expect(page).toHaveURL(/\/account\/wechat-notifications\?role=player$/)
  expect(binding).toBe(1)
})

test('official QR uses backend amount and stops on a cancelled order', async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem('delta-h5:session:'+location.host+':user','fixture'))
  let orders = 0
  await fixtureApi(page,route => {
    if (path(route)==='/api/order/42') {
      orders++
      return ok(route,{ id:42, amount:59, status:orders<3?'PENDING_PAYMENT':'CANCELLED' })
    }
    if (path(route)==='/api/system/config/site') return ok(route,{wx_pay_enabled:'true',wx_pay_official_enabled:'true'})
    if (path(route)==='/api/pay/wx/official/42') return ok(route,{authorizeUrl:'https://open.weixin.qq.com/connect/oauth2/authorize?state=example'})
    return route.fulfill({ status:404 })
  })
  await page.goto('/#/pages/order/pay?orderId=42&amount=0.01')
  await expect(page.getByRole('heading',{name:'¥59'})).toBeVisible()
  await page.getByRole('button',{name:'微信支付'}).click()
  await expect(page.getByRole('img',{name:'微信订单支付二维码'})).toBeVisible()
  await expect(page.getByText('订单状态已变更，请刷新订单。')).toBeVisible()
  await expect(page.getByRole('img',{name:'微信订单支付二维码'})).toHaveCount(0)
})

test('phone proof must precede explicit WeChat account merge', async ({page})=>{
  const trace: string[] = []
  const captchaImage = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII='
  await fixtureApi(page,route=>{
    const name = path(route)
    if (name.endsWith('/wechat/exchange')) { trace.push('exchange'); return ok(route,{bindTicket:'b'.repeat(32)}) }
    if (name.endsWith('/captcha')) return ok(route,{captchaId:'local-fixture',image:captchaImage})
    if (name.endsWith('/wechat/phone/code')) { trace.push('sms'); return ok(route,{requestId:'local-sms',retryAfter:60}) }
    if (name.endsWith('/wechat/phone/complete')) {
      trace.push('proof')
      expect(route.request().postDataJSON()).toMatchObject({requestId:'local-sms',code:'123456'})
      return ok(route,{confirmationTicket:'c'.repeat(32)})
    }
    if (name.endsWith('/wechat/phone/confirm')) { trace.push('confirm'); return ok(route,{token:'local-test-token'}) }
    return route.fulfill({status:404})
  })
  await page.goto('/#/pages/login/index?redirect=/account&wechat_ticket='+'a'.repeat(32))
  await expect(page).toHaveURL(/\/login\/bind-phone$/)
  await expect(page.getByRole('img',{name:'图形验证码'})).toBeVisible()
  await page.getByLabel('手机号',{exact:true}).fill('13900000000')
  await page.getByLabel('图形验证码',{exact:true}).fill('123456')
  await page.getByRole('button',{name:'获取验证码'}).click()
  await page.getByLabel('短信验证码',{exact:true}).fill('123456')
  await page.getByRole('button',{name:'验证并绑定'}).click()
  await expect(page.getByRole('button',{name:'确认合并'})).toBeVisible()
  expect(trace).toEqual(['exchange','sms','proof'])
  await page.getByRole('button',{name:'确认合并'}).click()
  await expect(page).toHaveURL(/\/account$/)
  expect(trace).toEqual(['exchange','sms','proof','confirm'])
})

test('balance pay refuses to charge after a server amount change', async ({page})=>{
  await page.addInitScript(() => localStorage.setItem('delta-h5:session:'+location.host+':user','fixture'))
  let reads=0, writes=0
  await fixtureApi(page,route=>{
    if(path(route)==='/api/order/42') return ok(route,{id:42,amount:++reads===1?59:65,status:'PENDING_PAYMENT'})
    if(path(route)==='/api/user/wallet') return ok(route,{balance:'100.00'})
    if(path(route)==='/api/system/config/site') return ok(route,{wx_pay_enabled:'false'})
    if(path(route)==='/api/pay/balance/42') {writes++;return ok(route,{})}
    return route.fulfill({status:404})
  })
  await page.goto('/orders/42/pay')
  await page.getByRole('button',{name:/^余额支付/}).click()
  await page.getByRole('button',{name:'确认余额支付'}).click()
  await expect(page.getByRole('alert')).toHaveText('订单金额已变化，请重新确认')
  await expect(page.getByRole('heading',{name:'¥65'})).toBeVisible()
  expect(writes).toBe(0)
})
