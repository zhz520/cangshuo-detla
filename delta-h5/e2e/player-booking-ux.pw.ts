import {expect,type Page} from '@playwright/test'
import {test} from './apiFixture'
import {join,resolve} from 'node:path'
import {mkdir} from 'node:fs/promises'

const demo={id:37,nickname:'岚舟',levelName:'导师',isOnline:1,canOrder:true,avatar:'/file/avatar.webp',coverImage:'/file/cover.webp',
  serviceTypes:'双排,复盘',skillTags:'控图,带练,指挥,战术',gameLevel:'巅峰',orderCount:0,avgRating:4.9,completeRate:98,
  followerCount:0,priceIncreaseRate:10,albumImages:['/file/one.webp','/file/two.webp'],introduction:'双排教练\n擅长配合。',
  story:'第一次带队时，最难的是沟通。\n'.repeat(14),voiceDuration:9,voiceUrl:'/file/demo-voice.webm'}
type Options={user?:boolean;busy?:boolean;quote?:'mismatch'|'flash'|'fullOnSubmit';pause?:boolean}
async function fixture(page:Page,options:Options={}){
  const calls:{p:string;method:string}[]=[],orders:Record<string,unknown>[]=[],quotes:URLSearchParams[]=[]
  let follow=false,failFollow=false
  if(options.user)await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','synthetic-player-booking'))
  await page.route('**/file/*.webp',r=>r.request().url().includes('avatar')?r.fulfill({path:resolve('public/static/images/demo-player-yeyu.webp'),contentType:'image/webp'}):r.fulfill({path:resolve('e2e/fixtures/covers',r.request().url().includes('cover')?'squad.webp':'controller.webp'),contentType:'image/webp'}))
  await page.route('**/api/**',async r=>{
    const req=r.request(),u=new URL(req.url()),p=u.pathname.slice(4),method=req.method()
    if(p==='/system/config/site' && u.searchParams.get('view')==='age-confirmation')return r.fallback()
    calls.push({p,method});const send=(data:unknown)=>r.fulfill({json:{code:200,data}})
    const reject=(msg:string)=>r.fulfill({json:{code:400,msg,data:null}})
    const privatePath=p==='/workbench/summary'||/^\/(order(?:\/|$)|common\/chat\/|message\/|user\/(?!auth\/)|app\/players\/37\/chat)/.test(p)
    expect(req.headers().authorization,p).toBe(privatePath?'Bearer synthetic-player-booking':undefined)
    const must=(m:string)=>expect(method,p).toBe(m)
    if(p==='/user/auth/password-login'){must('POST');return send({token:'synthetic-player-booking'})}
    if(p==='/app/players/37/chat'){must('POST');return send({id:72})}
    if(p==='/user/follows/37'){
      expect(['POST','DELETE']).toContain(method)
      if(failFollow){failFollow=false;return reject('关注操作暂不可用')}
      follow=method==='POST';return send({following:follow,followerCount:follow?1:0})
    }
    if(p==='/order'){must('POST');orders.push(req.postDataJSON());return send({id:541})}
    must('GET')
    if(p==='/order/quote'){
      quotes.push(u.searchParams)
      if(options.quote==='flash')return reject('秒杀商品不支持指定打手、等级或优惠券叠加')
      if(options.quote==='fullOnSubmit' && quotes.length>1)return reject('指定打手当前订单已满，请重新选择')
      return send({productId:91,skuId:61,designatedPlayerId:options.quote==='mismatch'?99:37,productName:'双排复盘',baseAmount:50,amount:55,priceIncreaseRate:10,priceIncreaseAmount:5})
    }
    const person={...demo,...(options.busy?{canOrder:false,orderUnavailableReason:'打手当前订单已满，请稍后再来'}:{})}
    const data:Record<string,unknown>={
      '/system/config/theme':{id:'default'},'/system/config/site':{order_purchase_enabled:options.pause?'false':'true',player_directory_enabled:'true',order_guest_checkout_enabled:'true',wx_pay_enabled:'true',wx_pay_official_enabled:'true'},
      '/app/players':{records:[person,{id:38,nickname:'离线成员',canOrder:false,isOnline:0}],pages:1},'/app/players/categories':[{id:2,name:'导师'}],'/app/players/layout':{layout:'list'},
      '/app/players/37':person,'/app/players/37/reviews':{records:[{id:1,rating:4,content:'善于配合',createdAt:'2026-11-01'}],pages:1},
      '/product/list':{records:[{id:91,name:'双排复盘'}],pages:1},'/product/91':{},'/app/product/91/skus':{required:true,items:[{id:61,name:'一小时',stock:3,price:50}]},
      '/user/auth/login-policy':{passwordEnabled:true},'/user/auth/captcha':{captchaId:'local-challenge',image:'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/4p8AAAAASUVORK5CYII='},
      '/user/coupons/mine':[], '/user/follows/37/status':{following:follow},'/order/541':{id:541,amount:55,status:'PENDING_PAYMENT',designatedPlayerId:37},'/user/wallet':{balance:0},
      '/workbench/summary':{},'/common/chat/session/72': {id:72,status:'ACTIVE',targetName:demo.nickname},'/common/chat/message/list': {records:[],pages:1}
    }
    expect(Object.hasOwn(data,p),p).toBe(true);return send(data[p])
  })
  return {calls,orders,quotes,failNextFollow:()=>{failFollow=true}}
}
async function login(page:Page){
  await page.getByLabel('手机号',{exact:true}).fill('1'+'0'.repeat(10))
  await page.getByLabel('密码',{exact:true}).fill('local-fixture-only')
  await page.getByLabel('图形验证码',{exact:true}).fill('414141')
  await page.getByRole('checkbox').check()
  await page.getByRole('button',{name:'登录',exact:true}).click()
}
async function shot(page:Page,name:string){
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1)).toBe(true)
  if(process.env.DELTA_VISUAL_DIR){
    const out=join(process.env.DELTA_VISUAL_DIR,'player-booking');await mkdir(out,{recursive:true})
    await page.screenshot({path:join(out,name+'.png'),animations:'disabled',scale:'css'})
  }
}
test('目录预约 → 选择服务 → 按原打手登录恢复 → 指定 SKU 两次同价核对、只创建一次',async({page})=>{
  const {calls,quotes,orders}=await fixture(page)
  await page.goto('/players')
  const row=page.getByRole('article').filter({hasText:'岚舟'})
  await expect(row).toContainText('战术')
  await expect(page.getByRole('article').filter({hasText:'离线成员'}).getByRole('link',{name:'预约'})).toHaveCount(0)
  await row.getByRole('link',{name:'预约'}).click()
  const panel=page.getByRole('region',{name:'选择预约服务'})
  await expect(panel).toContainText('岚舟');await shot(page,'service-selection')
  await panel.getByRole('link',{name:'双排复盘'}).click()
  await page.getByRole('link',{name:'登录后下单'}).click()
  await expect.poll(()=>new URL(page.url()).searchParams.get('redirect')).toBe('/checkout/91?player=37')
  expect(quotes).toHaveLength(0);await login(page)
  await expect(page.getByRole('region',{name:'指定打手'})).toContainText('岚舟')
  await expect(page.getByLabel('派单方式')).toHaveCount(0)
  await page.getByLabel('选择规格').selectOption('61')
  await expect(page.getByRole('region',{name:'订单报价'})).toContainText('¥55.00')
  await shot(page,'named-quote');await page.getByRole('button',{name:'提交订单'}).click()
  await expect(page).toHaveURL(/\/orders\/541\/pay$/)
  expect(quotes).toHaveLength(2)
  for(const q of quotes)expect([q.get('productId'),q.get('skuId'),q.get('designatedPlayerId'),q.get('playerLevelId')]).toEqual(['91','61','37',null])
  expect(orders).toEqual([{productId:'91',skuId:'61',designatedPlayerId:'37',amount:'55.00',quantity:1,extraFields:{}}])
  expect(calls.some(c=>c.p.includes('/guest')||c.p.includes('/pay/'))).toBe(false)
})
for(const [mode,text] of [['mismatch','未取得匹配当前选择的有效报价'],['flash','秒杀商品不支持指定打手'],['fullOnSubmit','指定打手当前订单已满']] as const){
  test('服务端不接受指定：'+mode+'，不以普通订单兜底',async({page})=>{
    const {orders,quotes}=await fixture(page,{user:true,quote:mode})
    await page.goto('/checkout/91?player=37&sku=61')
    if(mode==='fullOnSubmit')await page.getByRole('button',{name:'提交订单'}).click()
    await expect(page.getByText(text,{exact:false}).first()).toBeVisible()
    expect(orders).toHaveLength(0);expect(quotes.length).toBe(mode==='fullOnSubmit'?2:1)
    expect(quotes.every(q=>q.get('designatedPlayerId')==='37')).toBe(true)
  })
}
test('满单和无效参数都不能读取普通报价',async({page})=>{
  const {quotes,orders}=await fixture(page,{user:true,busy:true})
  await page.goto('/players/37?book=1')
  await expect(page.getByText('打手当前订单已满，请稍后再来')).toBeVisible()
  await expect(page.getByRole('region',{name:'选择预约服务'})).toHaveCount(0)
  for(const value of ['37','bad','']){
    await page.goto('/checkout/91?sku=61&player='+value)
    await expect(page.getByText(value==='37'?'打手当前订单已满，请稍后再来':'指定打手无效，请返回打手主页重新预约')).toBeVisible()
    await expect(page.getByRole('button',{name:'提交订单'})).toHaveCount(0)
  }
  expect(quotes).toHaveLength(0);expect(orders).toHaveLength(0)
})
test('关闭购买策略时，直接访问选择服务也不读取商品、不进结算',async({page})=>{
  const {calls}=await fixture(page,{pause:true});await page.goto('/players/37?book=1')
  await expect(page.getByText('购买已暂停')).toBeVisible()
  expect(calls.some(c=>c.p==='/product/list')).toBe(false)
})
test('公开资料、故事、相册滑动、关注失败和恢复、登录后明确发起当前会话',async({page})=>{
  const {calls,failNextFollow}=await fixture(page)
  await page.setViewportSize({width:320,height:720});await page.goto('/players/37')
  await expect(page.locator('.cover img')).toHaveAttribute('src','/file/cover.webp')
  await expect(page.locator('.hero-avatar img')).toHaveAttribute('src','/file/avatar.webp')
  await expect(page.getByText('0 人关注')).toBeVisible()
  await expect(page.getByRole('heading',{name:/语音介绍/})).toBeVisible();await expect(page.getByText('0:00 / 0:09')).toBeVisible();await expect(page.getByText('善于配合')).toBeVisible()
  await shot(page,'profile-320')
  await page.getByRole('button',{name:'展开故事'}).click();await expect(page.getByRole('button',{name:'收起故事'})).toHaveAttribute('aria-expanded','true')
  const opener=page.getByRole('button',{name:'预览打手相册第 1 张'});await opener.click()
  const dialog=page.getByRole('dialog',{name:'打手相册预览'}),stage=dialog.locator('.stage')
  await expect(dialog.getByRole('img')).toHaveClass(/loaded/)
  await stage.scrollIntoViewIfNeeded()
  const b=(await stage.boundingBox())!,cdp=await page.context().newCDPSession(page),y=b.y+b.height/2
  expect(b.x+b.width).toBeLessThanOrEqual(page.viewportSize()!.width)
  await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:b.x+b.width*.8,y}]})
  for(const ratio of [.65,.5,.35,.2])await cdp.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:b.x+b.width*ratio,y}]})
  await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});await cdp.detach()
  await expect(dialog.getByRole('img')).toHaveAttribute('src','/file/two.webp')
  await page.keyboard.press('Escape');await expect(opener).toBeFocused()
  await page.getByRole('link',{name:'登录后联系打手'}).click();await login(page)
  const chat=page.getByRole('button',{name:'联系打手',exact:true});await expect(chat).toBeFocused()
  expect(calls.filter(c=>c.p.endsWith('/chat'))).toHaveLength(0)
  failNextFollow();await page.getByRole('button',{name:'关注打手',exact:true}).click()
  await expect(page.getByRole('alert').filter({hasText:'关注操作暂不可用'})).toBeVisible()
  await page.getByRole('button',{name:'关注打手',exact:true}).click()
  await expect(page.getByText('1 人关注')).toBeVisible();await page.getByRole('button',{name:'取消关注'}).click()
  await expect(page.getByText('0 人关注')).toBeVisible()
  await chat.click();await expect(page).toHaveURL(/\/messages\/72$/)
  await expect.poll(()=>calls.some(c=>c.p==='/common/chat/message/list')).toBe(true)
  expect(calls.filter(c=>c.p.endsWith('/chat'))).toEqual([{p:'/app/players/37/chat',method:'POST'}])
})

test('语音播放器：元数据、键盘定位、暂停、离页释放与错误重试',async({page})=>{
  await fixture(page)
  const size=8000*8,wav=Buffer.alloc(size+44,128)
  wav.write('RIFF',0);wav.writeUInt32LE(size+36,4);wav.write('WAVEfmt ',8)
  wav.writeUInt32LE(16,16);wav.writeUInt16LE(1,20);wav.writeUInt16LE(1,22);wav.writeUInt32LE(8000,24);wav.writeUInt32LE(8000,28)
  wav.writeUInt16LE(1,32);wav.writeUInt16LE(8,34);wav.write('data',36);wav.writeUInt32LE(size,40)
  let broken=true
  await page.route('**/file/demo-voice.webm',r=>{
    if(broken)return r.abort('failed')
    const range=/^bytes=(\d+)-(\d*)$/.exec(r.request().headers().range??'')
    const start=range?Number(range[1]):0,end=range?.[2]?Math.min(wav.length-1,Number(range[2])):wav.length-1
    return r.fulfill({status:range?206:200,body:wav.subarray(start,end+1),contentType:'audio/wav',headers:{
      'Accept-Ranges':'bytes',...(range?{'Content-Range':`bytes ${start}-${end}/${wav.length}`}:{})
    }})
  })
  await page.goto('/players/37')
  const bar=page.getByRole('group',{name:'打手语音介绍'}), slider=bar.getByRole('slider'), media=bar.locator('audio')
  await expect(bar).toContainText('0:00 / 0:09')
  await expect(media).not.toHaveAttribute('controls','')
  await bar.getByRole('button',{name:'播放'}).click()
  await expect(bar.getByRole('status')).toContainText('重试')
  broken=false
  await bar.getByRole('button',{name:'播放'}).click()
  await expect.poll(()=>media.evaluate((el:HTMLAudioElement)=>el.currentTime)).toBeGreaterThan(0)
  await expect(slider).toHaveAttribute('max','8')
  await bar.getByRole('button',{name:'暂停'}).click()
  await slider.focus();await slider.press('End');await slider.press('ArrowLeft')
  await expect.poll(()=>media.evaluate((el:HTMLAudioElement)=>el.currentTime)).toBeGreaterThan(7)
  await slider.press('Home');await bar.getByRole('button',{name:'播放'}).click()
  const previous=await media.elementHandle()
  await page.getByRole('button',{name:'返回',exact:true}).click()
  await expect(bar).toHaveCount(0)
  expect(await previous!.evaluate((el:HTMLAudioElement)=>el.paused&&!el.hasAttribute('src'))).toBe(true)
})
