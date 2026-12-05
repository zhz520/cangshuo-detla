import { expect, test, type Page } from '@playwright/test'

const now = Date.UTC(2026, 11, 2, 8)
const photo = '/static/images/home-hero-operator.jpg'
const banners = [41,42,43].map(id => ({id, imageUrl:photo, title:'活动 '+id, linkType:'product', linkValue:String(id)}))
const purchase = { nickname:'匿名买家', product_name:'双人训练', productId:41, purchasedAtMs:now-120_000 }

async function fixture(page:Page, {theme='default', enabled=true, site={}}:{theme?:string;enabled?:boolean;site?:Record<string,string>}={}) {
  let feedEnabled=enabled, reads=0, flashReads=0
  const writes:string[]=[]
  await page.route('**/*', async route => {
    const url=new URL(route.request().url()), path=url.pathname
    if(url.origin!=='http://127.0.0.1:18741') return route.abort()
    if(!path.startsWith('/api/')) return route.continue()
    if(route.request().method()!=='GET') {
      writes.push(path)
      return route.abort()
    }
    let data:unknown=[]
    if(path.endsWith('/config/site')) data={age_confirmation_enabled:'false',...site}
    if(path.endsWith('/config/theme')) data={id:theme,userSwitchEnabled:'false'}
    if(path.endsWith('/public/bootstrap')) data={site:{age_confirmation_enabled:'false',...site},banners,categories:[],products:[]}
    if(path.endsWith('/purchase-feed')) {reads++;data={enabled:feedEnabled,items:[purchase]}}
    if(path.endsWith('/flash-sale/home')) {
      flashReads++
      const sale={id:71,productId:41,productName:'双人训练',price:'8.00',originalPrice:'20.00',soldCount:3,totalStock:5,remainingStock:2,
        startsAtMs:now+4000,endsAtMs:now+12000,published:true,state:'UPCOMING'}
      data={serverNow:now,items:[sale,{...sale,id:72,productName:'库存抢完',startsAtMs:now-1000,soldCount:5,remainingStock:0,state:'SOLD_OUT'}]}
    }
    if(path.endsWith('/app/product/41')) data={product:{id:41,name:purchase.product_name,price:20,sellStatus:1}}
    if(path.endsWith('/skus')) data={required:false,items:[]}
    return route.fulfill({json:{code:200,data}})
  })
  return {writes,reads:()=>reads,flashReads:()=>flashReads,disable:()=>{feedEnabled=false}}
}

for(const width of [320,390]) for(const theme of ['default','dark','neumorphism']) {
  test(`首页秒杀库存、价格、倒计时及窄屏 · ${width} ${theme}`,async({page})=>{
    await page.setViewportSize({width,height:780})
    await page.emulateMedia({reducedMotion:'reduce'})
    await page.clock.install({time:now})
    const api=await fixture(page,{theme})
    await page.goto('/')
    await expect(page.locator('html')).toHaveAttribute('data-theme',theme)
    const section=page.getByRole('region',{name:'限时秒杀'})
    const live=section.getByRole('listitem').filter({hasText:'双人训练'})
    const sold=section.getByRole('listitem').filter({hasText:'库存抢完'})
    await expect(live.getByRole('button',{name:'未开抢'})).toBeDisabled()
    await expect(sold.getByRole('button',{name:'已售罄'})).toBeDisabled()
    await expect(live).toContainText('已抢 3 件')
    await expect(live).toContainText('剩余 2 件，共 5 件')
    await expect(live.locator('.stock-track i')).toHaveAttribute('style','width: 60%;')
    await expect(live).toContainText('4折')
    const clock=live.locator('.flash-time span')
    const initial=await clock.innerText()
    const reads=api.flashReads()
    await page.clock.runFor(1100)
    await expect(clock).not.toHaveText(initial)
    expect(api.flashReads()).toBe(reads)
    await page.clock.fastForward(4100)
    await expect(live.getByRole('link',{name:'去抢购：双人训练'})).toHaveAttribute('href','/products/41?flash=71')
    const pill=page.getByRole('link',{name:/匿名买家/})
    await expect(pill).toBeVisible()
    expect(await live.evaluate(el=>el.scrollWidth<=el.clientWidth)).toBe(true)
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width)
    await page.clock.fastForward(12000)
    await expect(section).toHaveCount(0)
    expect(api.writes).toEqual([])
  })
}

test('弹幕使用真实 CSS 动画；减少动态改用淡入淡出，支持触屏打开商品',async({page})=>{
  await page.clock.setFixedTime(now)
  const api=await fixture(page)
  await page.goto('/')
  const pill=page.getByRole('link',{name:'匿名买家 2分钟前购买了双人训练'})
  await expect(pill).toBeAttached()
  const position=()=>pill.evaluate(el=>el.getBoundingClientRect().left)
  const start=await position()
  await expect.poll(position).toBeLessThan(start-10)
  await page.emulateMedia({reducedMotion:'reduce'})
  await expect(pill).toHaveCSS('transform','none')
  await expect.poll(async()=>Number(await pill.evaluate(el=>getComputedStyle(el).opacity))).toBeGreaterThan(.8)
  await pill.tap()
  await expect(page).toHaveURL(/\/products\/41$/)
  expect(api.writes).toEqual([])
})

test('弹幕可关闭；重新进入后关闭开关会撤下已显示动态',async({page})=>{
  await page.emulateMedia({reducedMotion:'reduce'})
  await page.clock.install({time:now})
  const api=await fixture(page)
  await page.goto('/')
  const feed=page.getByRole('complementary',{name:'最近购买动态'})
  await expect(feed).toBeVisible()
  await feed.getByRole('button',{name:'关闭购买动态'}).tap()
  await expect(feed).toHaveCount(0)
  const reads=api.reads()
  await page.reload()
  await expect(feed).toBeVisible()
  expect(api.reads()).toBeGreaterThan(reads)
  api.disable()
  await page.clock.fastForward(46000)
  await expect(feed).toHaveCount(0)
  await page.reload()
  await expect.poll(api.reads).toBeGreaterThan(reads+2)
  await expect(feed).toHaveCount(0)
  expect(api.writes).toEqual([])
})

for(const effect of ['slide','fade','card']) {
  test(`租户轮播配置 · ${effect} 手势、键盘、不循环、自定义间隔`,async({page})=>{
    await page.clock.install({time:now})
    await fixture(page,{site:{banner_transition:effect,banner_interval_ms:'8000',banner_loop:'false',banner_aspect_ratio:'16/9',banner_image_fit:'contain'}})
    await page.goto('/')
    const region=page.getByRole('region',{name:'活动'})
    const dots=page.getByRole('group',{name:'活动轮播控制'})
    const current=(i:number)=>expect(dots.getByRole('button',{name:'查看第 '+i+' 张活动'})).toHaveAttribute('aria-current','true')
    await expect(region.locator('..')).toHaveAttribute('data-banner-transition',effect)
    await current(1)
    await page.clock.fastForward(5100)
    await current(1)
    await page.clock.fastForward(3100)
    await current(2)
    // The fake-clock autoplay may still have a native compositor scroll in flight.
    // Start the independent real-touch scenario on a fresh reduced-motion rail.
    await page.emulateMedia({reducedMotion:'reduce'})
    await page.reload()
    await current(1)
    if(effect==='slide') await expect.poll(()=>region.evaluate(el=>Math.abs(el.scrollLeft))).toBeLessThan(1)
    const box=(await region.boundingBox())!
    const x=box.x+box.width*.87,y=box.y+48
    const cdp=await page.context().newCDPSession(page)
    try {
      await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x,y}]})
      // Exercise a one-slide drag, not an unpaced runner-speed-dependent fling.
      for(let i=1;i<=10;i++) {
        await cdp.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:x-i*box.width*.074,y}]})
        await new Promise(resolve=>setTimeout(resolve,32))
      }
      await new Promise(resolve=>setTimeout(resolve,140))
      await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]})
    } finally {await cdp.detach()}
    await current(2)
    await expect(page).toHaveURL(/\/$/)
    // Native scroll-snap may report the next dot before touch inertia has
    // settled. Start the separate keyboard scenario from a settled slide.
    if(effect==='slide') await expect.poll(()=>region.evaluate(el=>{
      const first=el.children[0] as HTMLElement, second=el.children[1] as HTMLElement
      return Math.abs(el.scrollLeft-(second.offsetLeft-first.offsetLeft))
    })).toBeLessThan(1)
    await region.press('End');await current(3)
    await region.press('ArrowRight');await current(3)
    await region.press('ArrowLeft');await current(2)
    await region.press('Home');await current(1)
  })
}
