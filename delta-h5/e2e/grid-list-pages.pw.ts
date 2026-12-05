import { expect, type Page } from '@playwright/test'
import { test, fixtureApi } from './apiFixture'
import { homeBootstrap } from './fixtures/homeBootstrap'

const rows=Array.from({length:20},(_,i)=>({id:i+1,name:'服务 '+(i+1),nickname:'队员 '+(i+1),price:9,status:1,isOnline:1,canOrder:true}))
const account=(tenant:string,userId:number)=>'fixture.'+Buffer.from(JSON.stringify({tenantId:tenant,userId})).toString('base64url')+'.fixture'
async function setup(page:Page) {
  const config={licensed:true,layout:'compact',fail:false,layoutReads:0}
  await fixtureApi(page,async route=>{
    const p=new URL(route.request().url()).pathname.slice(4)
    if(p==='/app/players/layout'){
      config.layoutReads++
      return route.fulfill({status:config.fail?503:200,json:{code:config.fail?503:200,data:{licensed:config.licensed,layout:config.layout}}})
    }
    const site={player_directory_enabled:'true',order_purchase_enabled:'true'}
    const data=p==='/public/bootstrap'?homeBootstrap({site,products:rows}):
      p==='/system/config/site'?site:
      p==='/product/category/tree'?[{id:1,name:'训练'}]:
      ['/app/players','/product/list','/user/follows','/user/favorites'].includes(p)?{records:rows,pages:1}:
      /^\/app\/players\/\d+$/.test(p)?rows[0]:
      /^\/app\/product\/\d+$/.test(p)?{product:rows[0]}:[]
    await route.fulfill({json:{code:200,data}})
  })
  return config
}
const switcher=(page:Page)=>page.getByRole('group',{name:'列表显示方式'})
const select=(page:Page,mode:'grid'|'list')=>switcher(page).getByRole('button',{name:mode==='grid'?'网格视图':'列表视图'}).click()
const mode=(page:Page,value:string)=>expect(switcher(page)).toHaveAttribute('data-mode',value)
async function login(page:Page,token:string){
  await page.evaluate(t=>localStorage.setItem('delta-h5:session:'+location.host+':user',t),token)
  await page.reload()
}
test('首页推荐与分类独立记忆；双向切换不换卡、不改查询、不溢出',async({page})=>{
  await page.setViewportSize({width:320,height:720});await setup(page)
  await page.goto('/');await mode(page,'grid')
  const cards=page.locator('[data-morph-key]')
  await expect(cards).toHaveCount(20)
  const original=await cards.first().elementHandle()
  await select(page,'list');await expect(cards.first()).toHaveClass(/result-row/)
  expect(await original!.evaluate(el=>el.isConnected)).toBe(true)
  await page.goto('/catalog?category=1');await mode(page,'list')
  await select(page,'grid');await expect(cards.first()).toHaveClass(/card/)
  expect(new URL(page.url()).search).toBe('?category=1')
  expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)
  await page.reload();await mode(page,'grid')
  await page.goto('/');await mode(page,'list')
})
test('手动优先于最新打手预设；重新进入、关闭授权或网络失败时不恢复付费样式',async({page})=>{
  const c=await setup(page);await page.goto('/players')
  const roster=page.locator('.roster')
  await expect(roster).toHaveAttribute('data-layout','compact')
  await select(page,'grid');await page.reload();await expect(roster).toHaveAttribute('data-layout','grid')
  await select(page,'list');await expect(roster).toHaveAttribute('data-layout','compact')
  c.layout='grid';await page.reload();await expect(roster).toHaveAttribute('data-layout','list')
  const before=c.layoutReads
  await page.locator('.player-link').first().click();await expect(page).toHaveURL(/players\/1$/)
  c.licensed=false;c.layout='compact';await page.goBack()
  await expect.poll(()=>c.layoutReads).toBeGreaterThan(before)
  await expect(roster).toHaveAttribute('data-layout','grid');await expect(switcher(page)).toHaveCount(0)
  c.fail=true;await page.reload();await expect(roster).toHaveAttribute('data-layout','grid')
  await expect(switcher(page)).toHaveCount(0)
})
test('刷新及换用户、换租户后不会借用对方的会话偏好',async({page})=>{
  await setup(page);await page.goto('/catalog');await mode(page,'list')
  await login(page,account('a',11));await select(page,'grid')
  await login(page,account('a',12));await mode(page,'list')
  await login(page,account('b',11));await mode(page,'list')
  await login(page,account('a',11));await mode(page,'grid')
  const keys=await page.evaluate(()=>Object.keys(sessionStorage).filter(x=>x.includes('delta-h5:layout')))
  expect(keys.length).toBe(1);expect(keys[0]).not.toContain('fixture.')
})
test('关注独立于收藏；浏览器后退在关注数据到达后恢复滚动',async({page})=>{
  await setup(page);await page.goto('/account/library');await login(page,account('a',13))
  await page.getByRole('button',{name:'打手关注'}).click();await select(page,'grid')
  await page.getByRole('button',{name:'商品收藏'}).click();await mode(page,'list')
  await page.getByRole('button',{name:'打手关注'}).click();await mode(page,'grid')
  const link=page.locator('.library-entry a').nth(12)
  await link.scrollIntoViewIfNeeded()
  const top=await page.evaluate(()=>window.scrollY);expect(top).toBeGreaterThan(100)
  await link.click();await expect(page).toHaveURL(/players\/13$/)
  await page.route('**/api/user/follows?*',async r=>{await new Promise(done=>setTimeout(done,180));await r.fallback()})
  await page.goBack();await mode(page,'grid');await expect(page.getByRole('button',{name:'打手关注'})).toHaveAttribute('aria-pressed','true')
  await expect.poll(()=>page.evaluate(()=>scrollY)).toBe(top)
})

test('指定打手选服务切换只重排，结算目标和打手参数不变',async({page})=>{
  await setup(page);await page.goto('/players/1?book=1')
  await mode(page,'list')
  const first=page.locator('[data-morph-key]').first()
  await expect(first).toHaveAttribute('href','/checkout/1?player=1')
  await select(page,'grid');await expect(first).toHaveClass(/card/)
  await expect(first).toHaveAttribute('href','/checkout/1?player=1')
})
test('分类第二页切为网格后进入详情，返回时重读第二页并恢复滚动',async({page})=>{
  await setup(page)
  const reads:number[]=[]
  await page.route('**/api/product/list?*',async r=>{
    const n=Number(new URL(r.request().url()).searchParams.get('pageNum'));reads.push(n)
    await r.fulfill({json:{code:200,data:{pages:2,records:rows.map(item=>({...item,id:item.id+(n-1)*20}))}}})
  })
  await page.goto('/catalog?category=1');await select(page,'grid')
  await page.getByRole('button',{name:'加载更多服务'}).click()
  const link=page.locator('[data-morph-key="product:38"]')
  await link.scrollIntoViewIfNeeded();const top=await page.evaluate(()=>scrollY)
  await link.click();await expect(page).toHaveURL(/products\/38$/)
  await page.goBack();await mode(page,'grid');await expect(link).toBeInViewport()
  expect(reads).toEqual([1,2,1,2])
  await expect.poll(()=>page.evaluate(()=>scrollY)).toBe(top)
})
