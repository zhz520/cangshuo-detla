import {expect,type Page} from '@playwright/test'
import {test,fixtureApi} from './apiFixture'
import {homeBootstrap} from './fixtures/homeBootstrap'

const long='合成活动与服务说明'.repeat(9)+'ABC1234567890'
const wide='/static/layout-fixture.svg'
const home=homeBootstrap({site:{age_confirmation_enabled:'false'},
  banners:[1,2,3].map(id=>({id,imageUrl:wide,title:long})),
  categories:Array.from({length:8},(_,i)=>({id:i+1,name:'项目 '+(i+1)+' '+long.slice(0,12),iconSize:80,hasChildren:false})),
  products:Array.from({length:20},(_,i)=>({id:i+1,name:long,subtitle:'FIXTURE-'+('0123456789'.repeat(7)),coverImage:wide,price:88}))})
async function geometry(page:Page){
  return page.evaluate(()=>{
    const rect=(selector:string,index=0)=>{
      const r=document.querySelectorAll(selector)[index].getBoundingClientRect()
      return [Math.round(r.left),Math.round(r.right)]
    }
    const screen=document.querySelector<HTMLElement>('.screen')!,style=getComputedStyle(screen)
    const track=parseFloat(style.gridTemplateColumns),bounds=screen.getBoundingClientRect()
    const start=bounds.left+parseFloat(style.paddingLeft),end=bounds.right-parseFloat(style.paddingRight)
    const title=document.querySelector<HTMLElement>('a.notice-entry > span')!
    return {track,start,end,titleClipped:title.scrollWidth>title.clientWidth,viewport:innerWidth,document:document.documentElement.scrollWidth,screen:rect('.screen'),
      header:rect('.topbar'),banner:rect('.banner-strip'),categories:rect('.home-categories'),search:rect('.home-search'),
      notice:rect('.notice-entry'),topics:rect('.head-topics'),more:rect('.featured-tools > .button'),nav:rect('.tabbar'),
      leftCard:rect('[data-product-presentation]'),rightCard:rect('[data-product-presentation]',1),
      cover:rect('[data-product-presentation] img',1)}
  })
}
for(const theme of ['default','dark','neumorphism'])test('首页正文不随内容撑宽 · '+theme,async({page},info)=>{
  const errors:string[]=[]
  page.on('pageerror',e=>errors.push(e.message))
  if(theme!=='default')await page.addInitScript(()=>Reflect.deleteProperty(window,'ResizeObserver'))
  await page.emulateMedia({reducedMotion:'reduce'})
  await fixtureApi(page,r=>{
    const p=new URL(r.request().url()).pathname
    const data=p==='/api/public/bootstrap'?home:
      p==='/api/system/notice/active'?[{id:1,title:long,popupDisplay:0}]:
      p==='/api/product/recommend/categories'?Array.from({length:15},(_,i)=>({id:i+1,name:'合成推荐分类 '+(i+1)})):[]
    return r.fulfill({json:{code:200,data}})
  })
  await page.route('**/api/system/config/theme',r=>r.fulfill({json:{code:200,data:{id:theme,userSwitchEnabled:'false'}}}))
  await page.route('**/static/layout-fixture.svg',r=>r.fulfill({contentType:'image/svg+xml',
    body:'<svg xmlns="http://www.w3.org/2000/svg" width="2400" height="960"><rect width="100%" height="100%" fill="silver"/></svg>'}))
  await page.goto('/')
  await expect(page.locator('html')).toHaveAttribute('data-theme',theme)
  await expect(page.locator('.notice-entry')).toBeVisible()
  await expect(page.locator('.head-topics button')).toHaveCount(16)
  await expect(page.locator('[data-product-presentation]')).toHaveCount(20)
  await expect.poll(()=>page.locator('.banner img').first().evaluate(e=>(e as HTMLImageElement).naturalWidth)).toBe(2400)
  if(theme!=='default')await page.addStyleTag({content:'html {font-size:150%}'})
  expect(await page.evaluate(()=>typeof ResizeObserver==='function')).toBe(theme==='default')
  for(const width of [320,360,375,390,414,430]){
    await page.setViewportSize({width,height:800})
    const g=await geometry(page)
    info.annotations.push({type:'geometry',description:JSON.stringify(g)})
    for(const [key,box] of Object.entries(g)){
      if(!Array.isArray(box))continue
      expect(box[0],key+' left; '+JSON.stringify(g)).toBeGreaterThanOrEqual(0)
      expect(box[1],key+' right; '+JSON.stringify(g)).toBeLessThanOrEqual(width+1)
    }
    expect(g.track).toBeCloseTo(g.end-g.start,0)
    for(const box of [g.banner,g.categories,g.notice,g.topics,g.more,g.search,g.leftCard,g.rightCard]){
      expect(box[0]).toBeGreaterThanOrEqual(g.start-1)
      expect(box[1]).toBeLessThanOrEqual(g.end+1)
    }
    expect(g.titleClipped).toBe(true)
    expect(g.document).toBe(width)
    expect(g.leftCard[1]).toBeLessThan(g.rightCard[0])
    expect(g.cover).toEqual(g.rightCard)
    const rail=page.locator('.head-topics')
    expect(await rail.evaluate(e=>{e.scrollLeft=e.scrollWidth;return e.scrollLeft})).toBeGreaterThan(0)
    const carousel=page.locator('.banner-strip')
    expect(await carousel.evaluate(e=>e.scrollWidth>e.clientWidth)).toBe(true)
  }
  if(theme==='default')await test.step('360px：隔离公告最小宽度和首页轨道',async()=>{
    await page.setViewportSize({width:360,height:800})
    const implicit='.shell[data-view=home] .screen { grid-template-columns:none !important }'
    const autoMin='a.notice-entry { min-width:auto !important }'
    for(const [state,css] of Object.entries({old:implicit+autoMin,noticeOnly:implicit,trackOnly:autoMin})){
      const style=await page.addStyleTag({content:css})
      try{
        const g=await geometry(page)
        info.annotations.push({type:'attribution',description:JSON.stringify({state,...g})})
        expect(g.document).toBe(360)
        if(state==='old'){
          expect(g.track).toBeGreaterThan(g.end-g.start)
          expect(g.notice[1]).toBeGreaterThan(360)
          expect(g.rightCard[1]).toBeGreaterThan(360)
        }else{
          expect(g.track).toBeCloseTo(g.end-g.start,0)
          expect(g.notice[1]).toBe(g.end)
          expect(g.rightCard[1]).toBe(g.end)
        }
      }finally{await style.evaluate(e=>e.remove())}
    }
  })
  const tabs=page.getByRole('navigation',{name:'主导航'})
  const y=()=>page.evaluate(()=>scrollY)
  await page.evaluate(()=>scrollTo(0,520))
  const initial=await y()
  expect(initial).toBe(520)
  await tabs.locator('a[href="/catalog"]').click()
  await expect(page.locator('.shell')).toHaveAttribute('data-view','catalog')
  await tabs.locator('a[href="/"]').click()
  await expect(page.locator('.notice-entry')).toBeVisible()
  await expect.poll(y).toBeGreaterThan(300)
  const tabReturn=await y()
  await tabs.locator('a[href="/catalog"]').click()
  await expect(page.locator('.shell')).toHaveAttribute('data-view','catalog')
  await page.goBack()
  await expect(page.locator('.notice-entry')).toBeVisible()
  await expect.poll(()=>page.evaluate(()=>scrollY)).toBeGreaterThan(300)
  info.annotations.push({type:'navigation',description:JSON.stringify({initial,tabReturn,historyReturn:await y()})})
  expect(errors).toEqual([])
})
