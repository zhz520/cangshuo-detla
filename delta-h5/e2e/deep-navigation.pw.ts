import {homeBootstrap} from './fixtures/homeBootstrap'
import {expect,type Page,type Route,type TestInfo} from '@playwright/test'
import {fixtureApi,test} from './apiFixture'

const items=Array.from({length:24},(_,i)=>({id:i+1,name:'练习服务 '+(i+1),price:9.9}))
const tab=(page:Page,name:string)=>page.getByTestId('tabbar').getByRole('link',{name,exact:true})
const screen=(page:Page)=>page.locator('#content > .screen')
function gate(){let release!:()=>void;const promise=new Promise<void>(r=>{release=r});return {promise,release}}
async function data(page:Page,extra?:(route:Route,path:string)=>Promise<void>|undefined){
  await fixtureApi(page,r=>{
    const path=new URL(r.request().url()).pathname
    expect(r.request().method(),path).toBe('GET')
    const site={player_directory_enabled:'true',order_purchase_enabled:'true'}
    return extra?.(r,path)??r.fulfill({json:{code:200,data:
      path==='/api/public/bootstrap'?homeBootstrap({site,products:items.slice(0,20)}):
      path.endsWith('/config/site')?site:
      path.endsWith('/product/list')?{records:items,pages:1}:
      path==='/api/app/product/16'?{product:{...items[15],detail:'<p>服务须知</p>'.repeat(90)}}:
      path.endsWith('/category/tree')?[]:path.endsWith('/unread-count')?0:
      path.includes('/player/work/my')||path.includes('/player/order/hall')?{records:[],pages:1}:[]}})
  })
}
async function snap(page:Page,info:TestInfo,name:string){
  const path=info.outputPath(name+'.png')
  await page.screenshot({path})
  await info.attach(name,{path,contentType:'image/png'})
}
async function holdMessages(page:Page){
  const seen=gate(),resume=gate(),done=gate()
  await page.route(/\/assets\/ConversationListView-[^/]+\.js$/,async r=>{
    seen.release();await resume.promise;await r.continue();done.release()
  })
  return {seen:seen.promise,resume:resume.release,done:done.promise}
}

test('慢 Tab：保留原正文、焦点与底栏；重新点当前分类撤销迟到的目标',async({page},info)=>{
  await data(page);await page.goto('/catalog')
  const card=page.getByRole('link',{name:/练习服务 1\D/}).first()
  await expect(card).toBeVisible()
  await card.evaluate(el=>el.setAttribute('data-old-card','same'))
  const latch=await holdMessages(page)
  await tab(page,'消息').click();await latch.seen
  try{
    await expect(tab(page,'分类')).toHaveAttribute('aria-current','page')
    await expect(card).toHaveAttribute('data-old-card','same')
    await expect(screen(page)).toHaveCount(1)
    await snap(page,info,'01-waiting')
    await tab(page,'分类').focus();await page.keyboard.press('Enter')
  } finally {latch.resume()}
  await latch.done
  // Wait for the held module to finish evaluating, not merely for a successful click.
  await page.waitForLoadState('networkidle')
  await expect(page).toHaveURL(/\/catalog$/)
  await expect(tab(page,'分类')).toBeFocused()
  await expect(card).toHaveAttribute('data-old-card','same')
  await snap(page,info,'02-cancelled')
})
test('慢 Tab 的局部反馈；连续改选到我的，旧请求结束后不改标题和选中项',async({page},info)=>{
  await data(page);await page.goto('/catalog')
  const latch=await holdMessages(page);await tab(page,'消息').click();await latch.seen
  try{
    await expect(tab(page,'消息')).toHaveAttribute('aria-busy','true')
    await expect(tab(page,'分类')).toHaveAttribute('aria-current','page')
    await expect(page.getByRole('heading',{name:'分类',exact:true})).toBeVisible()
    await snap(page,info,'03-tab-pending')
    await tab(page,'我的').click()
    await expect(page).toHaveURL(/\/account$/)
  }finally{latch.resume()}
  await latch.done;await page.waitForLoadState('networkidle')
  await expect(tab(page,'我的')).toHaveAttribute('aria-current','page')
  await expect(page.getByTestId('tabbar').locator('[aria-busy=true]')).toHaveCount(0)
  await expect(screen(page)).toHaveCount(1)
})
for(const observer of ['native','unavailable'])test('长详情：滚动后返回仍可命中；浏览器回退等待列表重排而非丢失位置'+(observer==='native'?'':'（无 ResizeObserver）'),async({page},info)=>{
  if(observer==='unavailable')await page.addInitScript(()=>Reflect.deleteProperty(window,'ResizeObserver'))
  let lists=0
  const requested=gate(),resume=gate()
  await data(page,(r,p)=>p.endsWith('/product/list')&&++lists>1?(async()=>{
    requested.release();await resume.promise;await r.fulfill({json:{code:200,data:{records:items,pages:1}}})
  })():undefined)
  await page.goto('/catalog?sort=price_asc')
  const card=page.getByRole('link',{name:/练习服务 16/}).first()
  await card.scrollIntoViewIfNeeded()
  const top=await page.evaluate(()=>scrollY)
  expect(top).toBeGreaterThan(100)
  await card.click();await expect(page.getByRole('heading',{name:'详情与须知'})).toBeVisible()
  await expect(screen(page)).toHaveAttribute('data-motion','detail')
  await page.evaluate(()=>window.scrollTo(0,700))
  const back=page.getByRole('button',{name:'返回',exact:true})
  const pinned=await back.evaluate(el=>{const r=el.getBoundingClientRect();return r.y>=0 && el.contains(document.elementFromPoint(r.x+r.width/2,r.y+r.height/2))})
  await snap(page,info,'04-detail-scrolled')
  try{await page.goBack();await requested.promise;await expect(page).toHaveURL(/\/catalog\?sort=price_asc/)}finally{resume.release()}
  await expect(card).toBeVisible()
  await expect(screen(page)).toHaveAttribute('data-motion','back')
  await expect.poll(()=>page.evaluate(()=>scrollY)).toBeGreaterThanOrEqual(top-3)
  const restored=await page.evaluate(()=>scrollY)
  expect(Math.abs(restored-top)).toBeLessThanOrEqual(3)
  expect(pinned).toBe(true)
  await snap(page,info,'05-history-return')
  await page.goForward()
  await expect(page).toHaveURL(/\/products\/16$/)
  await expect(screen(page)).toHaveAttribute('data-motion','detail')
  await expect(page.getByRole('heading',{name:'详情与须知'})).toBeVisible()
  console.log('history coordinates:',JSON.stringify({saved:top,restored,pinned}))
})
test('无站内历史：收银台返回所属订单，不增加历史、不伪装前进',async({page},info)=>{
  await data(page);await page.goto('/orders/19/pay')
  const length=await page.evaluate(()=>history.length)
  await page.getByRole('button',{name:'返回',exact:true}).click()
  await expect(page).toHaveURL(/\/orders\/19$/)
  await expect(screen(page)).toHaveAttribute('data-motion','back')
  expect(await page.evaluate(()=>history.length)).toBe(length)
  await expect(page.getByRole('link',{name:'登录查看订单'})).toBeVisible()
  await snap(page,info,'06-cold-return')
})
for(const reduced of [false,true])test('打手四项导航：方向、唯一活动页和减少动态 '+reduced,async({page},info)=>{
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':player','fixture-player'))
  await page.emulateMedia({reducedMotion:reduced?'reduce':'no-preference'})
  await data(page);await page.goto('/work/player/hall')
  const bar=page.getByRole('navigation',{name:'打手导航'})
  await expect(bar.getByRole('link')).toHaveCount(4)
  await tab(page,'订单').click()
  await expect(page).toHaveURL(/\/work\/player\/orders$/)
  await expect(screen(page)).toHaveAttribute('data-motion','next')
  await expect(screen(page)).toHaveCSS('animation-name',reduced?'none':'navigation-tab-in')
  await expect(tab(page,'订单')).toHaveAttribute('aria-current','page')
  if(reduced)await expect(bar.locator('.tab-marker')).toHaveCSS('transition-duration','0s')
  await expect(screen(page)).toHaveCount(1)
  await snap(page,info,'07-player-'+(reduced?'reduced':'motion'))
})
test('目标 chunk 失败：原列表和路由保持、错误可读；再切其他页不残留',async({page},info)=>{
  await data(page);await page.goto('/catalog')
  await page.route(/\/assets\/ConversationListView-[^/]+\.js$/,r=>r.abort())
  await tab(page,'消息').click()
  await expect(page.getByRole('status').filter({hasText:'页面未打开'})).toBeVisible()
  await expect(page).toHaveURL(/\/catalog$/)
  await expect(tab(page,'分类')).toHaveAttribute('aria-current','page')
  await expect(page.getByRole('link',{name:/练习服务 16/})).toBeVisible()
  await snap(page,info,'08-failure')
  await tab(page,'我的').click()
  await expect(page).toHaveURL(/\/account$/)
  await expect(page.getByText('页面未打开，仍停留在当前页。')).toHaveCount(0)
})
test('客户连续切换：末次意图立即就位，标记和正文同帧停止，始终只有一个页面',async({page},info)=>{
  await page.setViewportSize({width:320,height:680})
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','nav-user-fixture'))
  await data(page);await page.goto('/catalog')
  for(const label of ['消息','首页','分类'])await tab(page,label).click()
  const frames=await page.getByTestId('tabbar').evaluate(async nav=>{
    const rows=[]
    for(const path of ['/messages','/catalog','/','/catalog']){
      const a=nav.querySelector<HTMLAnchorElement>('a[href="'+path+'"]')!
      a.focus();a.click()
      for(let i=0;i<90&&document.querySelector('.shell')?.getAttribute('data-view')!==({ '/messages':'messages','/catalog':'catalog','/':'home' } as Record<string,string>)[path];i++)await new Promise(requestAnimationFrame)
      const view=document.querySelector<HTMLElement>('#content > .screen')!
      rows.push({path:location.pathname,n:document.querySelectorAll('#content > .screen').length,
        focus:a===document.activeElement,motion:view.dataset.motion,barDuration:getComputedStyle(nav.querySelector('.tab-marker')!).transitionDuration})
    }
    return rows
  })
  expect(frames.map(x=>x.path)).toEqual(['/messages','/catalog','/','/catalog'])
  for(const f of frames){expect(f.n).toBe(1);expect(f.focus).toBe(true)}
  expect(frames.at(-1)).toMatchObject({motion:'none',barDuration:'0s'})
  await snap(page,info,'09-rapid-320')
})
test('游客返回订单：只读取游客订单，不读客户钱包、不启动支付',async({page})=>{
  await page.addInitScript(()=>sessionStorage.setItem('delta-h5:session:'+location.host+':guest','nav-guest-fixture'))
  const paths:string[]=[]
  await data(page,(r,p)=>{
    if(p.startsWith('/api/order/')){
      expect(r.request().headers().authorization).toBe('Bearer nav-guest-fixture');paths.push(p)
      return r.fulfill({json:{code:200,data:p==='/api/order/19'?{id:19,status:'PENDING_PAYMENT',productName:'游客测试服务',amount:8}:[]}})
    }
    expect(p).not.toBe('/api/user/wallet')
  })
  await page.goto('/orders/19/pay')
  await expect(page.getByRole('heading',{name:'¥8.00'})).toBeVisible()
  await page.getByRole('button',{name:'返回',exact:true}).click()
  await expect(page.getByRole('heading',{name:'游客测试服务'})).toBeVisible()
  await expect(screen(page)).toHaveAttribute('data-motion','back')
  expect(paths.filter(v=>v==='/api/order/19').length).toBeGreaterThanOrEqual(2)
  await expect(page.getByRole('link',{name:'再次下单'})).toHaveCount(0)
})
test('回退等待列表高度期间，用户自己的滚动优先，不迟到抢位',async({page})=>{
  const resume=gate(),reading=gate();let lists=0
  await data(page,(r,p)=>p.endsWith('/product/list')&&++lists>1?(async()=>{
    reading.release();await resume.promise;await r.fulfill({json:{code:200,data:{records:items,pages:1}}})
  })():undefined)
  await page.goto('/catalog?sort=price_asc')
  const card=page.getByRole('link',{name:/练习服务 16/}).first()
  await card.scrollIntoViewIfNeeded();expect(await page.evaluate(()=>scrollY)).toBeGreaterThan(300)
  await card.click();await expect(page.getByRole('heading',{name:'详情与须知'})).toBeVisible()
  try{
    await page.goBack();await reading.promise
    await expect(screen(page)).toHaveAttribute('data-motion','back')
    await page.mouse.wheel(0,-160)
    await page.evaluate(()=>new Promise(requestAnimationFrame))
  }finally{resume.release()}
  await expect(card).toBeVisible()
  await page.evaluate(()=>new Promise<void>(r=>requestAnimationFrame(()=>requestAnimationFrame(()=>r()))))
  expect(await page.evaluate(()=>scrollY)).toBeLessThan(100)
})
