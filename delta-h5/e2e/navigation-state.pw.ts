import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect, type Page, type Route } from '@playwright/test'
import { fixtureApi,test } from './apiFixture'

const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
const products=Array.from({length:24},(_,i)=>({id:i+1,name:'列表服务 '+(i+1),price:1}))
const nav=(page:Page,label:string)=>page.getByTestId('tabbar').getByRole('link',{name:label,exact:true})
async function storefront(page:Page, extra?:(r:Route,path:string)=>Promise<unknown>|undefined) {
  await fixtureApi(page,r=>{
    const p=new URL(r.request().url()).pathname
    const site={player_directory_enabled:'true'}
    return extra?.(r,p) ?? ok(r,
      p==='/api/public/bootstrap'?homeBootstrap({site,categories:[{id:8,name:'服务分类',hasChildren:false}],products:products.slice(0,20)}):
      p.endsWith('/config/site')?site:
      p.endsWith('/category/tree')?[{id:8,name:'服务分类'}]:
      p.endsWith('/product/list')?{records:products,pages:1}:
      p.endsWith('/app/players')?{records:[],pages:1}:[])
  })
}

test('连点不叠页；主导航节点和键盘焦点常驻，减少动态直接显示',async({page})=>{
  await storefront(page)
  await page.goto('/')
  // Warm lazy chunks before asserting frame-by-frame navigation (not a network speed budget).
  for(const label of ['分类','打手','首页'])await nav(page,label).click()
  const sample=await page.getByTestId('tabbar').evaluate(async bar=>{
    const rows=[]
    for(const path of ['/catalog','/players','/','/catalog']){
      const a=bar.querySelector<HTMLAnchorElement>('a[href="'+path+'"]')!
      a.focus();a.click()
      // Use the committed shell, not a fixed delay assuming a fast runner.
      for(let n=0;n<90 && location.pathname!==path;n++)await new Promise(requestAnimationFrame)
      await new Promise(requestAnimationFrame)
      rows.push({path:location.pathname,screens:document.querySelectorAll('#content > .screen').length,
        current:a.getAttribute('aria-current'),same:bar===document.querySelector('.tabbar'),focused:a===document.activeElement})
    }
    return rows
  })
  expect(sample).toEqual(['/catalog','/players','/','/catalog'].map(path=>({path,screens:1,current:'page',same:true,focused:true})))
  await page.emulateMedia({reducedMotion:'reduce'})
  await nav(page,'打手').click()
  await expect(page.locator('.navigation-screen')).toHaveCSS('animation-name','none')
})

test('公开目录返回恢复允许的筛选和滚动；不恢复搜索、指定打手或任意查询参数',async({page})=>{
  await storefront(page)
  const current=page.locator('#content > .screen')
  await page.goto('/catalog?category=8&sort=sales')
  await expect(page.getByRole('link',{name:/列表服务 24/})).toBeAttached()
  await page.evaluate(()=>window.scrollTo(0,480))
  await expect.poll(()=>page.evaluate(()=>scrollY)).toBe(480)
  await nav(page,'打手').click()
  await expect(nav(page,'分类')).toHaveAttribute('href','/catalog?category=8&sort=sales')
  await nav(page,'分类').click()
  await expect(page).toHaveURL(/\/catalog\?category=8&sort=sales$/)
  await expect.poll(()=>page.evaluate(()=>scrollY)).toBe(480)

  await page.goto('/catalog?sort=sales&q=fixture-only&player=49&unlisted=ignored')
  await expect(current).toBeVisible()
  await nav(page,'我的').click()
  await expect(nav(page,'分类')).toHaveAttribute('href','/catalog?sort=sales')
  await nav(page,'分类').click()
  await expect(page).toHaveURL(/\/catalog\?sort=sales$/)
  expect(await page.evaluate(()=>scrollY)).toBe(0)
  await nav(page,'首页').click()
  await page.reload()
  await expect(nav(page,'分类')).toHaveAttribute('href','/catalog')
})

test('同页查询不换壳；私有消息离开即卸载，返回重新读，不显示上次结果',async({page})=>{
  let reads=0
  let release!:()=>void
  const gate=new Promise<void>(resolve=>{release=resolve})
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','navigation-fixture'))
  await storefront(page,(r,p)=>{
    if(p.endsWith('/chat/session/list')){
      const n=++reads
      return (n===2?gate:Promise.resolve()).then(()=>ok(r,[{id:11,targetName:'样例会话',lastMessage:'本轮内容 '+n}]))
    }
  })
  await page.goto('/catalog')
  const screen=page.locator('#content > .screen')
  await screen.evaluate(el=>el.setAttribute('data-original','yes'))
  await page.getByRole('link',{name:'搜索商品',exact:true}).click()
  await expect(screen).toHaveAttribute('data-original','yes')
  await nav(page,'消息').click()
  await expect(page.getByText('本轮内容 1')).toBeVisible()
  await nav(page,'分类').click()
  await expect(page.getByText('本轮内容 1')).toHaveCount(0)
  await nav(page,'消息').click()
  try {
    await expect.poll(()=>reads).toBe(2)
    await expect(page.getByText('本轮内容 1')).toHaveCount(0)
  } finally {release()}
  await expect(page.getByText('本轮内容 2')).toBeVisible()
})

test('460ms 商品共享航迹中途切换减少动态时立即还原彩色图片和端点',async({page})=>{
  const product={id:1,name:'彩色测试图',coverImage:'/file/navigation-color.svg',price:1}
  await page.route('**/file/navigation-color.svg',r=>r.fulfill({contentType:'image/svg+xml',
    body:'<svg xmlns="http://www.w3.org/2000/svg" width="40" height="30"><path fill="red" d="M0 0h40v30H0z"/></svg>'}))
  await storefront(page,(r,p)=>{
    if(p.endsWith('/product/list'))return ok(r,{records:[product],pages:1})
    if(p.endsWith('/app/product/1'))return ok(r,{product})
  })
  await page.goto('/catalog')
  const card=page.locator('[data-shared-media="product:1"] img')
  await expect(card).toHaveClass(/loaded/)
  await page.getByRole('link',{name:/彩色测试图/}).click()
  const flight=page.locator('[data-shared-flight="product:1"]')
  expect(await flight.evaluate(el=>el.getAnimations()[0]?.effect?.getTiming().duration)).toBe(460)
  await expect(flight.locator('img').first()).toHaveCSS('filter','none')
  await page.emulateMedia({reducedMotion:'reduce'})
  await expect(flight).toHaveCount(0)
  const hero=page.locator('[data-shared-media="product:1"][data-shared-end="hero"]')
  await expect(hero).toBeVisible()
  await expect(hero.locator('img')).toHaveCSS('filter','none')
  await page.goBack()
  await expect(card).toBeVisible()
  await expect(flight).toHaveCount(0)
})


test('匿名无参数分类只保一页：往返是同一列表节点且不重发 GET；TTL 到期拒绝旧报价',async({page})=>{
  const t=Date.UTC(2026,0,1)
  await page.clock.install({time:t})
  let reads=0,release!:()=>void
  const gate=new Promise<void>(r=>{release=r})
  await storefront(page,(r,p)=>{
    if(p!=='/api/product/list')return
    expect(r.request().method()).toBe('GET')
    const n=++reads
    return (n===2?gate:Promise.resolve()).then(()=>ok(r,{records:[{id:1,name:'报价批次 '+n,price:n*10}],pages:1}))
  })
  await page.goto('/catalog')
  const first=page.getByRole('link',{name:/报价批次 1/})
  await expect(first).toContainText('10')
  const original=await first.elementHandle()
  await nav(page,'打手').click()
  await expect(first).toHaveCount(0)
  expect(await original!.evaluate(el=>el.isConnected)).toBe(false)
  await expect(page.locator('#store-header-actions')).not.toContainText('报价批次')
  // A return inside the lifetime must not extend the deadline assigned at initial entry.
  await page.clock.setSystemTime(t+9_000)
  await nav(page,'分类').click()
  await expect(first).toBeVisible()
  expect(await first.evaluate((el,ref)=>el===ref,original)).toBe(true)
  expect(reads).toBe(1)

  await nav(page,'打手').click()
  await expect(page.locator('.shell')).toHaveAttribute('data-view','players')
  expect(await original!.evaluate(el=>el.isConnected)).toBe(false)
  await page.clock.setSystemTime(t+16_000)
  await nav(page,'分类').click()
  try{
    await expect.poll(()=>reads).toBe(2)
    await expect(first).toHaveCount(0)
  }finally{release()}
  await expect(page.getByRole('link',{name:/报价批次 2/})).toContainText('20')
  expect(await original!.evaluate(el=>el.isConnected)).toBe(false)
})

test('同屏过滤只读一次；离开过滤列表不后台重查，返回同一筛选重新读且不闪旧结果',async({page})=>{
  const reads:string[]=[]
  let release!:()=>void
  const slowReturn=new Promise<void>(r=>{release=r})
  await storefront(page,(r,p)=>{
    if(p!=='/api/product/list')return
    expect(r.request().method()).toBe('GET')
    const sort=new URL(r.request().url()).searchParams.get('orderBy')!
    const n=reads.push(sort)
    return (n===3?slowReturn:Promise.resolve()).then(()=>ok(r,{records:[{id:11,name:sort+' 结果 '+n,price:5}],pages:1}))
  })
  await page.goto('/catalog')
  await expect(page.getByRole('link',{name:/sort 结果 1/})).toBeVisible()
  const screen=await page.locator('#content > .screen').elementHandle()
  await page.getByLabel('排序').selectOption('sales')
  const filtered=page.getByRole('link',{name:/sales 结果 2/})
  await expect(filtered).toBeVisible()
  const previous=await filtered.elementHandle()
  expect(await page.locator('#content > .screen').evaluate((el,first)=>el===first,screen)).toBe(true)
  await nav(page,'打手').click()
  await expect(page.locator('.shell')).toHaveAttribute('data-view','players')
  expect(await previous!.evaluate(el=>el.isConnected)).toBe(false)
  expect(reads).toEqual(['sort','sales'])
  await nav(page,'分类').click()
  try{
    await expect(page).toHaveURL(/\/catalog\?sort=sales$/)
    await expect.poll(()=>reads.slice()).toEqual(['sort','sales','sales'])
    await expect(filtered).toHaveCount(0)
  }finally{release()}
  await expect(page.getByRole('link',{name:/sales 结果 3/})).toBeVisible()
  expect(await previous!.evaluate(el=>el.isConnected)).toBe(false)
})

for(const role of ['user','player','cs','guest'] as const)
  test('非匿名普通分类不可保留 · '+role,async({page})=>{
    await page.addInitScript(role=>{
      const store=role==='guest'?sessionStorage:localStorage
      store.setItem('delta-h5:session:'+location.host+':'+role,'role-boundary-fixture')
    },role)
    let reads=0
    await storefront(page,(r,p)=>{
      if(p!=='/api/product/list')return
      expect(r.request().method()).toBe('GET')
      expect(r.request().headers().authorization).toBeUndefined()
      return ok(r,{records:[{id:17,name:'当前批次 '+(++reads),price:1}],pages:1})
    })
    await page.goto('/catalog')
    const original=await page.getByRole('link',{name:/当前批次 1/}).elementHandle()
    await nav(page,'打手').click()
    await expect(page.locator('.shell')).toHaveAttribute('data-view','players')
    expect(await original!.evaluate(el=>el.isConnected)).toBe(false)
    expect(reads).toBe(1)
    await nav(page,'分类').click()
    await expect(page.getByRole('link',{name:/当前批次 2/})).toBeVisible()
    expect(reads).toBe(2)
    expect(await original!.evaluate(el=>el.isConnected)).toBe(false)
  })

test('搜索、指定打手、进入私有页及身份变更均不复用分类实例',async({page,context})=>{
  let reads=0
  await storefront(page,(r,p)=>{
    if(p.endsWith('/product/list')){reads++;return ok(r,{records:[products[0]],pages:1})}
  })
  const item=page.getByRole('link',{name:/列表服务 1/})
  for(const [start,away] of [['/catalog?q=测试','打手'],['/catalog?player=7','打手'],['/catalog','消息']]){
    await page.goto(start)
    await expect(item).toBeVisible()
    const original=await item.elementHandle(), prior=reads
    await nav(page,away).click()
    await expect(page.locator('.shell')).toHaveAttribute('data-view',away==='打手'?'players':'messages')
    await nav(page,'分类').click()
    await expect(item).toBeVisible()
    expect(await item.evaluate((el,ref)=>el===ref,original)).toBe(false)
    expect(reads).toBe(prior+1)
  }
  const original=await item.elementHandle(),prior=reads
  await nav(page,'打手').click()
  await expect(page.locator('.shell')).toHaveAttribute('data-view','players')
  // A real same-origin storage event, not a manual mutation of the shell.
  const peer=await context.newPage()
  const peerURL=new URL('/navigation-storage-fixture',page.url()).href
  await peer.route(peerURL,r=>r.fulfill({contentType:'text/html',body:'<title>Storage fixture</title>'}))
  await peer.goto(peerURL)
  await peer.evaluate(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','new-navigation-fixture'))
  await peer.close()
  await nav(page,'分类').click()
  await expect(item).toBeVisible()
  expect(await item.evaluate((el,ref)=>el===ref,original)).toBe(false)
  expect(reads).toBe(prior+1)
  await page.reload()
  await expect(item).toBeVisible()
  const signedIn=await item.elementHandle(),signedReads=reads
  await nav(page,'打手').click()
  await expect(page.locator('.shell')).toHaveAttribute('data-view','players')
  await nav(page,'分类').click()
  await expect(item).toBeVisible()
  expect(await item.evaluate((el,ref)=>el===ref,signedIn)).toBe(false)
  expect(reads).toBe(signedReads+1)
})

test('详情进退有位移但不改变视口固定控件坐标',async({page})=>{
  await storefront(page,(r,p)=>p.endsWith('/app/product/1')?ok(r,{product:products[0]}):undefined)
  await page.goto('/catalog')
  // Capture start / end geometry synchronously at animationstart (independent of test runner latency).
  await page.evaluate(()=>{
    const observed:{path:string;dx:number;fixedDx:number}[]=[]
    Object.assign(window,{navigationGeometry:observed})
    document.addEventListener('animationstart',e=>{
      const el=e.target
      if(e.animationName!=='navigation-detail-in'||!(el instanceof HTMLElement))return
      const a=el.getAnimations().find(a=>a instanceof CSSAnimation&&a.animationName===e.animationName)
      if(!a)return
      const pin=document.createElement('div');pin.style.cssText='position:fixed;left:8px;top:8px';el.append(pin)
      a.pause();a.currentTime=0
      const x=el.getBoundingClientRect().x,fixed=pin.getBoundingClientRect().x
      a.currentTime=Number(a.effect!.getTiming().duration)
      observed.push({path:location.pathname,dx:x-el.getBoundingClientRect().x,fixedDx:fixed-pin.getBoundingClientRect().x})
      pin.remove();a.finish()
    })
  })
  await page.getByRole('link',{name:/列表服务 1(?:\D|$)/}).first().click()
  await expect(page).toHaveURL(/\/products\/1$/)
  const geometry=()=>page.evaluate(()=>(window as unknown as {navigationGeometry:{path:string;dx:number;fixedDx:number}[]}).navigationGeometry)
  await expect.poll(async()=>(await geometry()).length).toBe(1)
  await page.goBack()
  await expect.poll(async()=>(await geometry()).length).toBe(2)
  const [out,back]=await geometry()
  expect(out.dx).toBeGreaterThan(5);expect(back.dx).toBeLessThan(-5)
  expect(out.fixedDx).toBe(0);expect(back.fixedDx).toBe(0)
})
