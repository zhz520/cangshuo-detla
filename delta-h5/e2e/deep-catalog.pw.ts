import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect, type Page } from '@playwright/test'
import { test } from './apiFixture'
import { resolve } from 'node:path'
import { mkdirSync } from 'node:fs'

const covers=['controller','escort','squad','headset'].map(name=>'/file/deep-'+name+'.webp')
const goods={id:74,name:'山海复盘课',subtitle:'双人组队 · 60 分钟',coverImage:covers[0],price:9.9,images:covers.slice(1),serviceMethod:'语音复盘'}
const people=[
  {id:51,nickname:'云鹤',orderCount:0,isOnline:1,canOrder:true},
  {id:52,nickname:'松岚',orderCount:7,isOnline:1,canOrder:true},
  {id:53,nickname:'离线导师',orderCount:10,isOnline:0,canOrder:false},
].map(p=>({...p,avatar:'/static/images/demo-player-yeyu.webp',levelName:'复盘组',levelIconPreset:'eclipse_crown',skillTags:'复盘,沟通',story:'先回看对局，再逐段拆解。',albumImages:[covers[1]]}))
type Role='visitor'|'player'|'user'
async function fixture(page:Page,role:Role='visitor',defaultCard=goods){
  if(role!=='visitor')await page.addInitScript(role=>localStorage.setItem('delta-h5:session:'+location.host+':'+role,'synthetic-deep-'+role),role)
  await page.route('**/file/deep-*.webp',r=>r.fulfill({path:resolve('e2e/fixtures/covers',new URL(r.request().url()).pathname.slice('/file/deep-'.length)),contentType:'image/webp'}))
  const reads:URL[]=[]
  const site={site_name:'山海电竞',order_purchase_enabled:'true',player_directory_enabled:'true'}
  const routes:Record<string,unknown>={
    '/product/flash-sale/home':{serverNow:Date.now(),items:[]},
    '/public/bootstrap':homeBootstrap({site,categories:[{id:12,name:'团队训练',hasChildren:true}],products:[defaultCard]}),
    '/system/config/theme':{id:'default'},'/system/config/site':site,
    '/product/category/tree':[{id:12,name:'团队训练',children:[{id:24,name:'小队复盘'}]}],
    '/system/notice/active':[],'/app/display/purchase-feed':{items:[]},'/product/recommend/categories':[],
    '/product/list':{records:[goods],pages:1},
    '/app/product/74':{product:goods,categoryName:'小队复盘'},'/app/product/74/skus':{required:false,items:[]},
    '/product/flash-sale/active':{active:false},'/order/review/product/74':{records:[],pages:1},
    '/app/players/layout':{layout:'list'},'/app/players/categories':[{id:2,name:'复盘组'}],'/app/players':{records:people,pages:1},
    '/app/players/52':people[1],'/app/players/52/reviews':{records:[],pages:1},'/workbench/summary':{},'/user/follows/52/status':{following:true},
  }
  await page.route('**/api/**',async r=>{
    const url=new URL(r.request().url()),key=url.pathname.slice(4)
    if(key==='/system/config/site' && url.searchParams.get('view')==='age-confirmation')return r.fallback()
    expect(r.request().method(),key).toBe('GET')
    const privateRead=key==='/workbench/summary'||key==='/user/follows/52/status'
    if(privateRead)expect(role,key).toBe('user')
    expect(r.request().headers().authorization,key).toBe(privateRead?'Bearer synthetic-deep-user':undefined)
    expect(Object.hasOwn(routes,key),key).toBe(true)
    reads.push(url)
    await r.fulfill({json:{code:200,data:routes[key]}})
  })
  return reads
}
async function shot(page:Page,name:string) {
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1)).toBe(true)
  if(!process.env.DELTA_VISUAL_DIR)return
  await page.evaluate(async()=>{
    await document.fonts.ready
    // The rail has offscreen, lazy slides. Decoding those would wait for a
    // scroll that this screenshot deliberately never performs.
    const inFrame=[...document.images].filter(i=>{
      const r=i.getBoundingClientRect()
      return i.complete && i.naturalWidth>0 && r.width>0 && r.height>0 &&
        r.left<innerWidth && r.right>0 && r.top<innerHeight && r.bottom>0
    })
    await Promise.all(inFrame.map(i=>i.decode()))
  })
  const dir=resolve(process.env.DELTA_VISUAL_DIR,'deep-catalog');mkdirSync(dir,{recursive:true})
  await page.screenshot({path:resolve(dir,name+'.png'),animations:'disabled',scale:'css'})
}
for(const width of [320,390])test('首页分类 → 筛选 → 多图详情 → 浏览器返回 · '+width,async({page})=>{
  await page.setViewportSize({width,height:844})
  const reads=await fixture(page)
  await page.goto('/')
  const browse=page.getByRole('region',{name:'按分类找服务'})
  await expect(browse.getByRole('searchbox')).toBeVisible()
  await expect(page.getByRole('link',{name:/山海复盘课/})).toContainText('¥9.90')
  await shot(page,'home-'+width)
  await browse.getByRole('link',{name:'团队训练'}).click()
  await page.getByRole('link',{name:'小队复盘',exact:true}).click()
  await page.getByRole('combobox',{name:'排序'}).selectOption('price_asc')
  await expect.poll(()=>reads.filter(u=>u.pathname.endsWith('/product/list')).at(-1)?.searchParams.get('orderBy')).toBe('price_asc')
  const last=reads.filter(u=>u.pathname.endsWith('/product/list')).at(-1)!
  expect(last.searchParams.get('categoryId')).toBe('24')
  expect(last.searchParams.get('parentCategoryId')).toBe('12')
  const list=page.url()
  await shot(page,'catalog-'+width)
  await page.getByRole('link',{name:/山海复盘课/}).click()
  await expect(page.getByRole('heading',{name:goods.name})).toBeVisible()
  await expect(page.getByText(/^已售/)).toHaveCount(0)
  const more=page.getByRole('navigation',{name:'更多商品图片'})
  await expect(more.getByRole('button')).toHaveCount(3)
  await shot(page,'product-'+width)
  const open=more.getByRole('button',{name:'预览商品图片 2'})
  await open.click()
  await expect(page.getByRole('dialog').getByRole('img')).toHaveAttribute('src',covers[2]!)
  await page.keyboard.press('Escape')
  await expect(open).toBeFocused()
  await page.goBack()
  await expect(page).toHaveURL(list)
  await expect(page.getByRole('link',{name:'小队复盘',exact:true})).toHaveAttribute('aria-current','true')
  await expect(page.getByRole('combobox',{name:'排序'})).toHaveValue('price_asc')
})

test('首页推荐分组与排序只留在本历史项：返回同组、新开首页仍是默认',async({page})=>{
  await fixture(page,'visitor',{...goods,name:'全部 · sort'})
  await page.route('**/api/product/recommend/categories',r=>r.fulfill({json:{code:200,data:[{id:7,name:'限时训练'}]}}))
  await page.route(u=>u.pathname==='/api/product/recommend',r=>{
    const q=new URL(r.request().url()).searchParams
    expect(q.has('categoryId') || ![null,'sort'].includes(q.get('orderBy'))).toBe(true)
    expect(r.request().method()).toBe('GET');expect(r.request().headers().authorization).toBeUndefined()
    return r.fulfill({json:{code:200,data:[{...goods,name:[q.get('categoryId')||'全部',q.get('orderBy')].join(' · ')}]}})
  })
  await page.goto('/')
  await expect(page.getByRole('link',{name:/全部 · sort/})).toBeVisible()
  await page.getByRole('button',{name:'限时训练'}).click()
  await page.getByRole('button',{name:'更多',exact:true}).click()
  await page.getByRole('button',{name:'价格由低到高'}).click()
  await page.getByRole('link',{name:/7 · price_asc/}).click()
  await expect(page.getByRole('heading',{name:goods.name})).toBeVisible()
  await page.goBack()
  await expect(page).toHaveURL(/\/$/)
  await expect(page.getByRole('button',{name:'限时训练'})).toHaveAttribute('aria-pressed','true')
  await expect(page.getByRole('link',{name:/7 · price_asc/})).toBeVisible()
  await page.goto('/players')
  await page.getByRole('navigation',{name:'主导航'}).getByRole('link',{name:'首页'}).click()
  await expect(page.getByRole('button',{name:'全部',exact:true})).toHaveAttribute('aria-pressed','true')
  await expect(page.getByRole('link',{name:/全部 · sort/})).toBeVisible()
})

for(const role of ['visitor','player','user'] as const)test('目录本地排序与在线筛选：详情返回不丢失、不重复分页 · '+role,async({page})=>{
  await page.setViewportSize({width:390,height:844})
  const reads=await fixture(page,role)
  const requests=()=>reads.filter(u=>u.pathname==='/api/app/players').length
  await page.goto('/players?level=2')
  const rows=page.locator('.roster-row')
  await expect(rows).toHaveCount(3)
  if(role==='visitor'){
    const badge=rows.first().locator('.level-tag-pill > .player-level-icon-wrap')
    await expect(badge).toBeVisible()
    await expect(badge).toHaveCSS('padding','0px')
    await expect(badge).toHaveCSS('background-color','rgba(0, 0, 0, 0)')
    // Measure layout, not the instantaneous scale transform of the animated preset.
    await expect(badge).toHaveCSS('width','14px')
    await expect(badge.locator('svg')).toHaveCSS('width','14px')
  }
  const initial=requests()
  await page.getByRole('combobox',{name:'已加载打手排序'}).selectOption('orders')
  await page.getByRole('checkbox',{name:'仅在线'}).check()
  await expect(rows).toHaveCount(2)
  await expect(rows.first()).toContainText('松岚')
  expect(requests()).toBe(initial)
  const location=page.url()
  if(role==='visitor')await shot(page,'players')
  await rows.first().getByRole('link',{name:/松岚/}).click()
  await expect(page.getByRole('heading',{name:'松岚'})).toBeVisible()
  if(role==='user')await expect(page.getByRole('button',{name:'取消关注'})).toBeVisible()
  else await expect(page.getByRole('link',{name:'登录后联系打手'})).toBeVisible()
  const primary=page.getByRole('link',{name:'指定此打手购买'})
  const album=page.getByRole('heading',{name:'相册'})
  await expect(primary).toBeInViewport()
  await album.scrollIntoViewIfNeeded();await expect(primary).toBeInViewport()
  if(role==='visitor')await shot(page,'player')
  await expect(page.getByRole('link',{name:'返回打手列表'})).toHaveCount(0)
  if(role==='player')await page.goBack()
  else await page.getByRole('button',{name:'返回',exact:true}).click()
  await expect(page).toHaveURL(location)
  await expect(page.getByRole('checkbox',{name:'仅在线'})).toBeChecked()
  await expect(page.getByRole('combobox',{name:'已加载打手排序'})).toHaveValue('orders')
  await expect(rows).toHaveCount(2)
  await expect(rows.first()).toContainText('松岚')
  expect(requests()).toBe(initial)
})
