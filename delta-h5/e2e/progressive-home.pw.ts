import { test, expect, type Page, type Route } from '@playwright/test'

const age='/api/system/config/site?view=age-confirmation', boot='/api/public/bootstrap'
const site={site_name:'镜像演练店', player_directory_enabled:'false',customer_service_home_icon_visible:'false'}
function latch(){let release!:()=>void;const wait=new Promise<void>(r=>release=r);return {wait,release}}
const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
type Options={policy?:ReturnType<typeof latch>;required?:boolean;first?:ReturnType<typeof latch>;maintenance?:boolean}
async function store(page:Page,opts:Options={}){
  const reads:string[]=[], errors:string[]=[],writes:string[]=[],external:string[]=[]
  let visits=0,docs=0
  page.on('pageerror',e=>errors.push(e.message))
  page.on('request',r=>{if(r.isNavigationRequest()&&r.frame()===page.mainFrame())docs++})
  await page.route('**/*',async r=>{
    const u=new URL(r.request().url()), path=u.pathname
    if(u.hostname!=='127.0.0.1'&&u.hostname!=='localhost'){external.push(u.origin);return r.abort()}
    if(!path.startsWith('/api/'))return r.continue()
    reads.push(path+u.search)
    if(r.request().method()!=='GET'||r.request().headers().authorization){writes.push(path);return r.abort()}
    if(path+u.search===age){await opts.policy?.wait;return ok(r,{age_confirmation_enabled:opts.required?'true':'false'})}
    if(path===boot){
      const n=++visits;if(n===1)await opts.first?.wait
      if(n===1&&opts.maintenance)return r.fulfill({status:503,json:{code:503,maintenance:true,msg:'维护'}})
      return ok(r,{site,banners:[],categories:[{id:17,name:'现场分类',hasChildren:false}],products:Array.from({length:32},(_,i)=>({
        id:91+i,name:'现场服务 '+(i+1)+' / '+n,price:10*n+i
      }))})
    }
    if(path.endsWith('/config/theme'))return ok(r,{id:'dark',userSwitchEnabled:'false'})
    if(path.endsWith('/config/site'))return ok(r,site)
    if(path.endsWith('/maintenance/status'))return ok(r,{suspended:true,updating:false})
    if(path.endsWith('/purchase-feed'))return ok(r,{enabled:false,items:[]})
    if(path.endsWith('/product/list'))return ok(r,{records:u.searchParams.get('keyword')?[{id:92,name:'实时搜索返回',price:55}]:[],pages:1})
    if(path.endsWith('/skus'))return ok(r,{required:false,items:[]})
    if(path.endsWith('/flash-sale/active'))return ok(r,{active:false})
    if(/\/app\/product\/\d+$/.test(path))return ok(r,{id:Number(path.split('/').at(-1)),name:'详情接口返回 '+path.split('/').at(-1),price:89})
    return ok(r,[])
  })
  return {reads,visits:()=>visits,done:()=>{expect([errors,writes,external]).toEqual([[],[],[]]);expect(docs).toBe(1)}}
}
const card=(page:Page,n:number)=>page.locator('#content [data-product-presentation][href="/products/'+n+'"]')
const nav=(page:Page)=>page.getByRole('navigation',{name:'主导航'})

test('门禁、慢聚合、整页商品和返回：只用每次入页的实时结果',async({page})=>{
  const policy=latch(),data=latch(),f=await store(page,{policy,required:true,first:data})
  try{
    await page.goto('/',{waitUntil:'commit'})
    await expect.poll(()=>f.reads.includes(age)).toBe(true)
    await expect(page.locator('#content')).toHaveCount(0)
    expect(f.reads.every(p=>[age,'/api/system/config/theme'].includes(p))).toBe(true)
    policy.release()
    await page.getByRole('button',{name:'未满 18 岁',exact:true}).click()
    await expect(page.getByRole('dialog',{name:'未满 18 岁暂不可进入'})).toBeVisible()
    await page.keyboard.press('Escape');expect(f.visits()).toBe(0)
    await page.getByRole('button',{name:'返回',exact:true}).click()
    await page.getByRole('button',{name:'已满 18 岁',exact:true}).click()
    await expect.poll(f.visits).toBe(1)
    await expect(page.locator('[data-product-presentation]')).toHaveCount(0)
    await expect(nav(page).getByRole('link',{name:'打手'})).toHaveCount(0)
    await expect(page.locator('html')).toHaveAttribute('data-theme','dark')
  }finally{policy.release();data.release()}
  await expect(page).toHaveTitle('镜像演练店')
  await expect(page.getByRole('link',{name:'联系客服'})).toHaveCount(0)
  await expect(page.locator('#content [data-product-presentation]')).toHaveCount(32)
  const last=card(page,122);await expect(last).toContainText('¥41.00')
  await last.scrollIntoViewIfNeeded();const y=await page.evaluate(()=>scrollY);expect(y).toBeGreaterThan(844)
  await last.click();await expect(page.getByRole('heading',{name:'详情接口返回 122'})).toBeVisible()
  await page.goBack();await expect(last).toContainText('¥51.00')
  await expect.poll(()=>page.evaluate(()=>scrollY)).toBeGreaterThan(y-64)
  expect(f.visits()).toBe(2);await expect(nav(page)).toHaveCount(1);f.done()
})

test('冷首页视图模块悬而未决：真壳可离开，迟到模块不会夺回焦点或挂第二个首页',async({page})=>{
  test.skip(process.env.DELTA_E2E_DIST!=='1','emitted module boundary')
  const hold=latch(),f=await store(page);let started=0
  await page.route('**/assets/HomeView-*.js',async r=>{started++;await hold.wait;await r.continue()})
  try{
    await page.goto('/',{waitUntil:'commit'});await expect.poll(()=>started).toBeGreaterThan(0)
    await expect(nav(page)).toBeVisible();await expect.poll(f.visits).toBe(1)
    await expect(page.locator('[data-product-presentation]')).toHaveCount(0)
    await nav(page).getByRole('link',{name:'分类'}).click()
    await expect(page).toHaveURL(/\/catalog$/);await expect(page.locator('.shell')).toHaveAttribute('data-view','catalog')
  }finally{hold.release()}
  await nav(page).getByRole('link',{name:'我的'}).click();await expect(page).toHaveURL(/\/account$/)
  await page.goBack();await expect(page).toHaveURL(/\/catalog$/);await expect(page.locator('.storefront-hero')).toHaveCount(0)
  await page.goBack();await expect(card(page,91)).toContainText('¥20.00')
  await expect(page.locator('.storefront-hero')).toHaveCount(1);await expect(page.locator('#content > .screen')).toHaveCount(1)
  expect(f.visits()).toBe(2);f.done()
})

test('聚合返回维护即离开首页：没有实卡、可检查状态、不能绕回商城',async({page})=>{
  const f=await store(page,{maintenance:true})
  await page.goto('/');await expect(page).toHaveURL(/\/maintenance$/)
  await expect(page.getByRole('heading',{name:'服务暂时停止'})).toBeVisible()
  await page.getByRole('button',{name:'检查是否恢复'}).click()
  await expect(page.getByText('服务暂未恢复')).toBeVisible()
  await expect(page.locator('[data-product-presentation]')).toHaveCount(0)
  expect(f.visits()).toBe(1);f.done()
})

test('搜索增强慢载：输入不丢，原生提交不等模块；回首页按当前词读建议',async({page})=>{
  test.skip(process.env.DELTA_E2E_DIST!=='1','emitted module boundary')
  const f=await store(page),hold=latch();let gets=0
  await page.route('**/assets/HomeSearchSuggestions-*.js',async r=>{gets++;await hold.wait;await r.continue()})
  try{
    await page.goto('/');await expect(card(page,91)).toBeVisible();expect(gets).toBe(0)
    const input=page.getByRole('searchbox');await input.fill('隔离提交');await expect.poll(()=>gets).toBe(1)
    await input.press('Enter');await expect(page).toHaveURL(/\/catalog\?q=/)
  }finally{hold.release()}
  await page.goBack();await expect(card(page,91)).toContainText('¥20.00')
  const input=page.getByRole('searchbox');await input.fill('当前输入')
  await expect(page.locator('.live-row')).toContainText('实时搜索返回')
  await page.locator('.live-row').click();await expect(page.getByRole('heading',{name:'详情接口返回 92'})).toBeVisible();f.done()
})

test('弱网首个可命中帧即发送真实指针，验证详情接口正文而不只检查 URL',async({page},info)=>{
  await page.setViewportSize({width:390,height:844})
  const cdp=await page.context().newCDPSession(page)
  await cdp.send('Network.enable')
  await cdp.send('Network.emulateNetworkConditions',{offline:false,latency:50,downloadThroughput:200000,uploadThroughput:100000})
  await cdp.send('Emulation.setCPUThrottlingRate',{rate:3})
  const f=await store(page)
  await page.addInitScript(()=>document.addEventListener('click',e=>{
    if(e.isTrusted && (e.target as Element)?.closest('[data-product-presentation]'))performance.mark('trusted-product-click')
  },true))
  await page.goto('/',{waitUntil:'commit'})
  const point=await page.evaluate(async()=>{
    for(let i=0;i<600;i++){
      await new Promise(requestAnimationFrame)
      const c=document.querySelector<HTMLAnchorElement>('a[data-product-presentation][href="/products/91"]')
      if(!c?.textContent?.includes('现场服务 1 / 1'))continue
      const b=c.getBoundingClientRect(),x=b.x+b.width/2,y=(Math.max(0,b.top)+Math.min(innerHeight,b.bottom))/2
      if(b.width>0 && b.height>0 && c.contains(document.elementFromPoint(x,y)))
        return {x,y,hit:performance.now(),navigation:!!document.querySelector('nav a[href="/catalog"]'),search:!!document.querySelector('input[type=search]')}
    }
    throw Error('no actual first hit')
  })
  await page.mouse.click(point.x,point.y)
  await expect(page.getByRole('heading',{name:'详情接口返回 91'})).toBeVisible()
  const trusted=await page.evaluate(()=>performance.getEntriesByName('trusted-product-click')[0]?.startTime)
  expect(trusted).toBeGreaterThanOrEqual(point.hit);expect(point.navigation&&point.search).toBe(true);f.done()
  await info.attach('first-frame-click',{body:JSON.stringify({...point,trusted}),contentType:'application/json'})
})

test('native product anchor: modified click opens a separate tab; Enter follows in place', async({page,context})=>{
  const f=await store(page)
  await page.goto('/')
  const link=card(page,91)
  await expect(link).toContainText('¥10.00')
  await expect(link).toHaveJSProperty('tagName','A')
  // No active credentials or real services: even the new tab must use fixtures.
  await context.route('**/*',r=>{
    const u=new URL(r.request().url())
    if(u.origin!==new URL(page.url()).origin)return r.abort()
    if(!u.pathname.startsWith('/api/'))return r.continue()
    if(r.request().method()!=='GET'||r.request().headers().authorization)return r.abort()
    return ok(r,u.pathname.endsWith('/config/site')?{age_confirmation_enabled:'false'}:
      u.pathname.endsWith('/config/theme')?{id:'default'}:
      u.pathname.endsWith('/app/product/91')?{id:91,name:'独立页详情',price:88}:[])
  })
  const popup=context.waitForEvent('page')
  await link.click({modifiers:['ControlOrMeta']})
  const opened=await popup
  await expect(opened).toHaveURL(/\/products\/91$/)
  await expect(opened.getByRole('heading',{name:'独立页详情'})).toBeVisible()
  await opened.close()
  await expect(page).toHaveURL(/\/$/)
  expect(f.visits()).toBe(1)
  await link.focus();await link.press('Enter')
  await expect(page.getByRole('heading',{name:'详情接口返回 91'})).toBeVisible()
  f.done()
})
