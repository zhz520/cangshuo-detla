import { expect } from '@playwright/test'
import { test } from './apiFixture'

const coverImage='/file/product-card-portrait.svg'
const mode=(m:string)=>JSON.stringify({mode:m})
const custom=JSON.stringify({mode:'custom',height:136,fit:'fill',align:'bottom',radius:12})
const products=[{id:1,name:'继承站点',coverImage,price:12},{id:2,name:'固定高度',coverImage,price:20,cardMedia:custom},
  {id:3,name:'保留比例',coverImage,price:22,cardMedia:mode('original')},{id:4,name:'主动裁剪',coverImage,price:24,cardMedia:mode('cover')}]

for(const [width,theme] of [[320,'default'],[360,'dark'],[390,'neumorphism'],[440,'default']] as const){
  test('商品卡片布局和媒体设置 '+width+' '+theme,async({page})=>{
    await page.setViewportSize({width,height:844})
    let release!:()=>void
    const pause=new Promise<void>(ok=>{release=ok})
    await page.route('**/file/product-card-portrait.svg',async route=>{
      await pause
      await route.fulfill({contentType:'image/svg+xml',body:'<svg xmlns="http://www.w3.org/2000/svg" width="100" height="230"><rect width="100" height="230" fill="steelblue"/></svg>'})
    })
    const site={age_confirmation_enabled:'false',product_card_media:mode('contain')}
    await page.route('**/api/**',async route=>{
      const u=new URL(route.request().url())
      if(u.searchParams.has('view')&&u.pathname.endsWith('/config/site'))return route.fallback()
      let data:unknown=[]
      if(u.pathname.endsWith('/public/bootstrap')) data={site,banners:[],categories:[],products}
      else if(u.pathname.endsWith('/config/site')) data=site
      else if(u.pathname.endsWith('/config/theme')) data={id:theme,userSwitchEnabled:'false'}
      else if(u.pathname.endsWith('/product/list')) data={records:products,pages:1}
      else if(u.pathname.endsWith('/product/recommend')) data=products
      await route.fulfill({json:{code:200,data}})
    })
    await page.goto('/',{waitUntil:'domcontentloaded'})
    const cardRows=page.locator('.cards [data-product-presentation]')
    await expect(cardRows).toHaveCount(4)
    await expect(page.locator('html')).toHaveAttribute('data-theme',theme)
    const frames=cardRows.locator('.card-media')
    await expect(frames.nth(0)).toHaveAttribute('data-card-media-mode','contain')
    await expect(frames.nth(2)).toHaveAttribute('data-card-media-mode','original')
    const positions=()=>cardRows.evaluateAll(nodes=>nodes.map(node=>{
      const a=node.getBoundingClientRect(), t=node.querySelector('.product-copy')!.getBoundingClientRect()
      return {left:a.left,top:a.top,right:a.right,bottom:a.bottom,textTop:t.top}
    }))
    const before=await positions()
    expect(before[0]!.top).toBeCloseTo(before[1]!.top,0)
    expect(before[0]!.bottom).toBeCloseTo(before[1]!.bottom,0)
    expect(before[0]!.textTop).toBeCloseTo(before[1]!.textTop,0)
    expect(before[0]!.right).toBeLessThan(before[1]!.left)
    expect(before[1]!.right).toBeLessThanOrEqual(width)
    release()
    await expect(frames.nth(0)).toHaveAttribute('data-media-state','ready')
    expect(await positions()).toEqual(before)
    await expect(frames.nth(0).locator('img')).toHaveCSS('object-fit','contain')
    await expect(frames.nth(1)).toHaveCSS('height','136px')
    await expect(frames.nth(1)).toHaveCSS('border-radius','12px')
    await expect(frames.nth(1).locator('img')).toHaveCSS('object-fit','fill')
    await expect(frames.nth(1).locator('img')).toHaveCSS('object-position','50% 100%')
    await expect(frames.nth(2).locator('img')).toHaveCSS('object-fit','scale-down')
    await expect(frames.nth(3).locator('img')).toHaveCSS('object-fit','cover')
    await expect(frames.nth(3)).toHaveAttribute('data-shared-end','card')
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width)
    await page.goto('/catalog')
    const list=page.locator('.result-row .card-media')
    await expect(list).toHaveCount(4)
    await expect(list.nth(0)).toHaveAttribute('data-card-media-mode','contain')
    await expect(list.nth(1)).toHaveCSS('height','136px')
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width)
  })
}
