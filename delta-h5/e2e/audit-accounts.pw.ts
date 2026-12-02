import {test, expect, type Page} from '@playwright/test'
import {captcha} from './fixtures/captcha'
import {mkdir} from 'node:fs/promises'
import { createHash } from 'node:crypto'
import { readFileSync } from 'node:fs'
import {join} from 'node:path'

// Anonymous, local public policy by default. Private data is synthetic and scoped to one role.
// Never forward an API call or external navigation to a real server.
type Read={data:unknown; role?:'user'|'player'}
const wrap=(data:unknown,role?:Read['role']):Read=>({data,role})
const png='data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII='
async function isolate(page:Page,host:string,site:Record<string,string>,reads:Record<string,Read>={},identity?:Read['role']){
  const problems:string[]=[]
  const landing='https://support.fixture.test/help'
  await page.addInitScript(({host,identity})=>{
    if(identity&&location.origin===host)localStorage.setItem('delta-h5:session:'+location.host+':'+identity,'audit-demo-'+identity)
  },{host,identity})
  await page.context().routeWebSocket('**/*',ws=>{
    const u=new URL(ws.url());if(u.host!==new URL(host).host||u.pathname!=='/ws/chat')problems.push('unexpected socket')
    // Isolated synthetic socket; do not connect to a service.
  })
  await page.context().route('**/*',async r=>{
    const req=r.request(),u=new URL(req.url())
    if(u.href===landing && req.isNavigationRequest() && req.method()==='GET'){
      if(req.headers().authorization||req.headers().referer)problems.push('unexpected referral/authorization')
      return r.fulfill({contentType:'text/html;charset=utf-8',body:'<h1>隔离帮助目的页</h1>'})
    }
    if(u.origin!==host){problems.push('off-origin request');return r.abort()}
    if(!u.pathname.startsWith('/api/'))return r.continue()
    const p=u.pathname.slice(4)
    const result=p==='/system/config/site'?wrap(u.searchParams.has('view')?{age_confirmation_enabled:'false'}:site):
      p==='/system/config/theme'?wrap({id:'default',userSwitchEnabled:'false'}):reads[p]
    if(req.method()!=='GET'||!result||req.headers().authorization!==(result?.role?'Bearer audit-demo-'+result.role:undefined)){
      problems.push(req.method()+' '+p);return r.fulfill({json:{code:400,message:'未声明的测试请求'}})
    }
    return r.fulfill({json:{code:200,data:result.data}})
  })
  return {landing,verify:()=>expect(problems).toEqual([])}
}
for(const path of ['/account','/account/services'])test('后台技术支持文案与目的页 '+path,async({page,baseURL})=>{
  const site={tech_support_text:'本店技术支持窗口',tech_support_url:'https://support.fixture.test/help'}
  const iso=await isolate(page,baseURL!,site)
  await page.goto(path)
  const link=page.getByRole('link',{name:site.tech_support_text})
  await expect(link).toHaveAttribute('href',iso.landing)
  await link.click(); await expect(page.getByRole('heading',{name:'隔离帮助目的页'})).toBeVisible()
  await page.reload();await expect(page.getByRole('heading',{name:'隔离帮助目的页'})).toBeVisible()
  await page.goBack();await expect(link).toBeVisible()
  site.tech_support_url='not-a-web-url';await page.reload()
  await expect(page.getByText(site.tech_support_text,{exact:true})).toBeVisible();await expect(link).toHaveCount(0)
  site.tech_support_text='';await page.reload()
  await expect(page.getByRole('heading',{level:1})).toBeVisible()
  await expect(page.getByText('本店技术支持窗口')).toHaveCount(0)
  iso.verify()
})
test('浏览器标题和匿名默认头像来自站点配置',async({page,baseURL})=>{
  const site={site_name:'后台品牌名',site_logo:'/static/images/demo-player-yeyu.jpg'}
  const iso=await isolate(page,baseURL!,site)
  await page.goto('/account')
  await expect(page).toHaveTitle('我的 · 后台品牌名')
  await expect(page.locator('.account-head .portrait img')).toHaveAttribute('src',/^\/static\/images\/demo-player-yeyu\.webp\?v=[a-f0-9]{16}$/)
  iso.verify()
})
for(const path of ['/messages','/account'])test('客服模式和真实外链字段 '+path,async({page,baseURL})=>{
  const site={customer_service_mode:'external',customer_service_external_url:'https://support.fixture.test/help'}
  const iso=await isolate(page,baseURL!,site,{'/system/notice/active':wrap([])})
  await page.goto(path);const link=page.getByRole('link',{name:'客服中心',exact:true})
  await expect(link).toHaveAttribute('href',iso.landing);await link.click()
  await expect(page.getByRole('heading',{name:'隔离帮助目的页'})).toBeVisible()
  await page.goBack();await expect(link).toHaveAttribute('href',iso.landing)
  site.customer_service_mode='internal';await page.reload()
  await expect(link).toHaveAttribute('href',/\/login\?redirect=/)
  iso.verify()
})
test.describe('微信内模拟 UA；不调用微信或交换身份',()=>{
  test.use({userAgent:'Mozilla/5.0 AuditBrowser MicroMessenger/8.0'})
  test('主登录方式、备选方式和同意门槛',async({page,baseURL})=>{
    const policy={primaryMethod:'WECHAT',wechatEnabled:true,phoneEnabled:true,passwordEnabled:true,available:true}
    const iso=await isolate(page,baseURL!,{},{
      '/user/auth/login-policy':wrap(policy),'/user/auth/captcha':wrap({captchaId:'local-demo',image:png})})
    await page.goto('/login')
    await expect(page.getByRole('button',{name:'微信快捷登录',exact:true})).toBeDisabled()
    await expect(page.getByRole('textbox',{name:'手机号',exact:true})).toHaveCount(0)
    await page.getByRole('button',{name:'手机号登录',exact:true}).click()
    await expect(page.getByRole('textbox',{name:'手机号',exact:true})).toBeVisible()
    policy.primaryMethod='PHONE'; await page.reload()
    await expect(page.getByRole('textbox',{name:'手机号',exact:true})).toBeVisible()
    await expect(page.getByRole('button',{name:'微信快捷登录',exact:true})).toHaveCount(0)
    await page.getByRole('button',{name:'微信登录',exact:true}).click()
    await page.getByRole('checkbox').check()
    await expect(page.getByRole('button',{name:'微信快捷登录',exact:true})).toBeEnabled()
    iso.verify()
  })
})
test.describe('登录参考布局 · 隔离策略与图形验证码',()=>{
  test.use({userAgent:'Mozilla/5.0 ReferencePreview MicroMessenger/8.0'})
  for(const width of [320,390])test('同入口三种布局、密码可见性和辅助入口 · '+width,async({page,baseURL})=>{
    await page.setViewportSize({width,height:844})
    const iso=await isolate(page,baseURL!,{},{
      '/user/auth/login-policy':wrap({primaryMethod:'WECHAT',phoneEnabled:true,passwordEnabled:true,wechatEnabled:true,available:true}),
      '/user/auth/captcha':wrap({captchaId:'local-reference',image:captcha}),
    })
    let cardLeft:number|undefined,cardWidth:number|undefined
    const shot=async(mode:string)=>{
      const box=(await page.locator('.access-card').boundingBox())!
      cardLeft??=box.x;cardWidth??=box.width; expect(box.x).toBe(cardLeft);expect(box.width).toBe(cardWidth)
      expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBe(width)
      const btn=page.locator('.access-card .primary')
      await expect(btn).toHaveCount(1);await expect(btn).toBeInViewport()
      if(process.env.DELTA_VISUAL_DIR){
        const dir=join(process.env.DELTA_VISUAL_DIR,'access-reference');await mkdir(dir,{recursive:true})
        await page.screenshot({path:join(dir,width+'-'+mode+'.png'),animations:'disabled',scale:'css'})
      }
    }
    await page.goto('/login');const agree=page.getByRole('checkbox')
    await expect(page.getByRole('heading',{name:'欢迎回来'})).toBeVisible()
    await expect(page.getByRole('button',{name:'微信快捷登录'})).toBeDisabled()
    await agree.check();await shot('wechat')
    await page.getByRole('button',{name:'手机号登录',exact:true}).click()
    await expect(page.getByRole('heading',{name:'手机号登录 / 注册'})).toBeFocused()
    await expect(page.getByRole('img',{name:'图形验证码'})).toBeVisible()
    await expect(page.getByRole('button',{name:'继续',exact:true})).toBeEnabled();await shot('phone')
    await page.getByRole('button',{name:'密码登录',exact:true}).click()
    const field=page.getByLabel('密码',{exact:true}),toggle=page.getByRole('button',{name:'显示密码'})
    await expect(field).toHaveAttribute('type','password');await expect(page.getByRole('img',{name:'图形验证码'})).toBeVisible();await shot('password');await field.fill('local-preview')
    await toggle.click();await expect(field).toHaveAttribute('type','text');await expect(field).toHaveValue('local-preview')
    await toggle.click();await expect(field).toHaveAttribute('type','password')
    await field.fill('')
    await page.getByRole('button',{name:'忘记密码？'}).click()
    await expect(page.getByRole('heading',{name:'找回密码'})).toBeFocused()
    await expect(page.getByLabel('确认新密码')).toHaveAttribute('autocomplete','new-password')
    await page.getByRole('button',{name:'密码登录',exact:true}).click()
    await expect(field).toHaveValue('');await expect(agree).toBeChecked();iso.verify()
  })
})
test('领券前展示后台有效天数及限额，停止发放仍可查已有券',async({page,baseURL})=>{
  const available=[{id:4,name:'预约券',type:'FIXED',coupon_value:6,min_spend:30,valid_days:14,per_user_limit:2}]
  const iso=await isolate(page,baseURL!,{},{
    '/user/coupons/available':wrap(available,'user'),'/user/coupons/mine':wrap([{id:8,name:'历史领取券',status:'AVAILABLE'}],'user')
  },'user')
  await page.goto('/account/coupons');await expect(page.getByText('领取后 14 天有效')).toBeVisible()
  await expect(page.getByText('每人限领 2 张')).toBeVisible()
  available.length=0;await page.reload();await expect(page.getByRole('button',{name:'领取',exact:true})).toHaveCount(0)
  await page.getByRole('button',{name:'我的优惠券'}).click()
  await expect(page.getByText('历史领取券')).toBeVisible();iso.verify()
})
test('消费展示区分停用、开启但为空和服务端记录',async({page,baseURL})=>{
  const rank={enabled:false,items:[] as {nickname:string;spend:string}[]}
  const iso=await isolate(page,baseURL!,{},{
    '/app/display/spend-ranking':wrap(rank),'/app/display/purchase-feed':wrap({enabled:true,items:[]})})
  await page.goto('/display');await expect(page.getByText('本站未开启消费排行')).toBeVisible()
  await page.getByRole('button',{name:'最近购买'}).click();await expect(page.getByText('暂无内容')).toBeVisible()
  rank.enabled=true;rank.items.push({nickname:'测**',spend:'16.80'});await page.reload()
  await expect(page.getByText('本月净消费 ¥16.80')).toBeVisible();iso.verify()
})
test('客服评价回读：已评价会话不能再提交；普通会话不是待评价',async({page,baseURL})=>{
  const room={id:17,targetType:'CS',targetName:'测试客服',rating:4,status:'CLOSED'}
  const iso=await isolate(page,baseURL!,{},{
    '/workbench/summary':wrap({systemUnread:0,chatUnread:0},'user'),'/system/notice/active':wrap([]),
    '/common/chat/session/list':wrap([room,{id:18,targetType:'PLAYER',targetName:'测试队长',status:'CLOSED'}],'user'),
    '/common/chat/session/17':wrap(room,'user'),'/common/chat/message/list':wrap({records:[],pages:1},'user')
  },'user')
  await page.goto('/messages');await expect(page.getByText('测试队长')).toBeVisible()
  await expect(page.getByText('待评价',{exact:true})).toHaveCount(0)
  await page.getByRole('link',{name:/测试客服/}).click()
  await expect(page.getByText('本次客服评分：4 星')).toBeVisible()
  await expect(page.getByRole('button',{name:'提交评价'})).toHaveCount(0);iso.verify()
})

test('公众号通知分别回显授权、启用、绑定和模板状态',async({page,baseURL})=>{
  const status={licensed:false,enabled:false,bound:false,templateReady:false}
  const iso=await isolate(page,baseURL!,{},{'/common/wechat/binding':wrap(status,'player')},'player')
  await page.goto('/account/wechat-notifications?role=player')
  await expect(page.getByText('本站尚未开通公众号通知。')).toBeVisible()
  status.licensed=true;status.bound=true;await page.reload()
  await expect(page.getByText('已绑定',{exact:true})).toBeVisible()
  await expect(page.getByText('公众号通知暂未启用。')).toBeVisible()
  status.enabled=true;await page.reload();await expect(page.getByText('部分通知模板尚未配置。')).toBeVisible()
  const trigger=page.getByRole('button',{name:'解除绑定',exact:true})
  await trigger.click()
  const panel=page.getByRole('dialog',{name:'解除打手的通知绑定？'})
  await expect(panel).toContainText('不再接收')
  await expect(panel.getByRole('button',{name:'取消'})).toBeFocused()
  await panel.getByRole('button',{name:'取消'}).click()
  await expect(trigger).toBeFocused()
  status.templateReady=true;await page.reload();await expect(page.getByText('已绑定',{exact:true})).toBeVisible()
  await expect(page.getByText('部分通知模板尚未配置。')).toHaveCount(0)
  iso.verify()
})

// Direct links do not pass through safeImage. Check actual HTTP responses,
// not just the path on an <img> or a static server's SPA fallback status.
const publishedJpegs = {
  beichen: '0fc230e809d8c0ec75da1a560e5a0020ef6d1d27f5f6fc702170bc5ce8cab236',
  xinghe: '5aa979f48cce6c398df3ef29124e37d9917c7f07c7ab31583eb492457effdb41',
  yeyu: 'a8f85bdab705ba465f3e618ddf0264cfcbf8f910eb587c9f66ce26dd8ff96f7f',
  zero: '7ffe9309a8c610bfc6ed9a45023d4a18a2c22d8aeaca467da82a8c13278e05e0',
}
test('published JPEG links and canonical WebPs decode without the SPA', async ({ page, baseURL }) => {
  const probe = new URL('/__avatar_probe__', baseURL)
  expect(probe.hostname).toBe('127.0.0.1')
  await page.route(probe.href, route => route.fulfill({ contentType: 'text/html', body: '<title>Avatar test</title>' }))
  await page.goto(probe.href)
  for (const [name, jpeg] of Object.entries(publishedJpegs)) {
    const stem = 'demo-player-' + name
    const stable = '/static/images/' + stem
    const legacy = '/assets/' + stem + '.' + jpeg.slice(0, 16) + '.jpg'
    const webp = createHash('sha256').update(readFileSync('public' + stable + '.webp')).digest('hex')
    for (const [url, mime, sha] of [
      [stable + '.jpg', 'image/jpeg', jpeg], [stable + '.jpg?v=old', 'image/jpeg', jpeg],
      [legacy, 'image/jpeg', jpeg], [legacy + '?v=old', 'image/jpeg', jpeg],
      [stable + '.webp', 'image/webp', webp], [stable + '.webp?v=' + webp.slice(0, 16), 'image/webp', webp],
    ]) {
      const result = await page.evaluate(async url => {
        const response = await fetch(url, { credentials: 'omit', redirect: 'error', cache: 'no-store' })
        const blob = await response.blob()
        const digest = await crypto.subtle.digest('SHA-256', await blob.arrayBuffer())
        const image = new Image()
        image.src = URL.createObjectURL(blob)
        try {
          await image.decode()
          return [response.status, response.headers.get('content-type')?.split(';')[0],
            image.naturalWidth, image.naturalHeight, Array.from(new Uint8Array(digest), b => b.toString(16).padStart(2, '0')).join('')]
        } finally { URL.revokeObjectURL(image.src) }
      }, url)
      expect(result, url).toEqual([200, mime, 320, 320, sha])
    }
  }
})
