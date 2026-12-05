import {traceFlight} from './flightTrace'
import { expect, test, type Page } from '@playwright/test'
import { mkdir, writeFile } from 'node:fs/promises'
import { join, resolve } from 'node:path'
import type { CatalogItem } from '../src/features/catalog/api'

const cover='/file/escort.webp'
const card:CatalogItem={id:71,name:'团队复盘',subtitle:'双人语音指导',coverImage:cover,price:9}
function gate(){let release!:()=>void;const waiting=new Promise<void>(ok=>release=ok);return {release,waiting}}
async function isolate(page:Page,origin:string,options:{detail?:Promise<void>;category?:Promise<void>;empty?:boolean;fail?:boolean;skus?:boolean;staleDone?:()=>void;longList?:boolean;portrait?:boolean}={}){
  // The wide source is the exact 837 × 358 escort artwork used by the reference fixture.
  // The synthetic poster has visible edge bands and text to detect real cropping on screen.
  const product={...card,coverImage:options.portrait?'/file/portrait.png':cover}
  const poster=options.portrait?await page.evaluate(()=>{
    const canvas=document.createElement('canvas');canvas.width=300;canvas.height=600
    const ctx=canvas.getContext('2d')!
    ctx.fillStyle='#fafafa';ctx.fillRect(0,0,300,600)
    ctx.fillStyle='#bb2255';ctx.fillRect(0,0,300,48)
    ctx.fillStyle='#1266aa';ctx.fillRect(0,552,300,48)
    ctx.fillStyle='#161616';ctx.font='23px sans-serif';ctx.fillText('首行 · 服务说明',16,80);ctx.fillText('末行 · 服务须知',16,536)
    return canvas.toDataURL('image/png').split(',')[1]!
  }):''
  const reads:URL[]=[],errors:string[]=[]
  page.on('pageerror',e=>errors.push(e.message))
  await page.context().route('**/*',async r=>{
    const u=new URL(r.request().url()),p=u.pathname.slice(4)
    if(u.origin!==origin){errors.push('off-origin '+u.host);return r.abort()}
    if(u.pathname===cover)return r.fulfill({path:resolve('e2e/fixtures/covers/escort.webp'),contentType:'image/webp'})
    if(u.pathname==='/file/portrait.png' && poster)return r.fulfill({contentType:'image/png',body:Buffer.from(poster,'base64')})
    if(u.pathname==='/file/training.webp')return r.fulfill({path:resolve('e2e/fixtures/covers/controller.webp'),contentType:'image/webp'})
    if(!u.pathname.startsWith('/api/'))return r.continue()
    reads.push(u)
    if(r.request().method()!=='GET'||r.request().headers().authorization){errors.push('unexpected private/write '+p);return r.abort()}
    const data:Record<string,unknown>={
      '/system/config/theme':{id:'default'},'/system/config/site':{age_confirmation_enabled:'false',order_purchase_enabled:'true'},
      '/product/category/tree':[{id:1,name:'训练',children:[{id:11,name:'进阶训练'}]},{id:2,name:'排位服务'}],
      '/app/product/71/skus':options.skus?{required:true,items:[
        {id:81,name:'双人复盘',price:62,stock:3},{id:82,name:'单人复盘',price:29,stock:0}
      ]}:{required:false,items:[]},'/product/flash-sale/active':{active:false},
      '/order/review/product/71':{records:options.empty?[]:[{id:8,userNickname:'匿名评价',rating:4,content:'排期沟通顺畅',createdAt:'2026-01-02'}],pages:1}
    }
    if(p==='/product/list'){
      if(u.searchParams.get('parentCategoryId')==='1' && !u.searchParams.get('categoryId'))await options.category
      data[p]={records:[...(options.longList?Array.from({length:18},(_,i)=>({...product,id:i+1,name:'训练场 '+(i+1)})):[]),{...product,name:u.searchParams.get('categoryId')==='2'?'排位指导':card.name}],pages:1}
    }
    if(p==='/app/product/71'){
      await options.detail
      if(options.fail)return r.fulfill({json:{code:404,msg:'商品不存在'}})
      data[p]={product:options.empty?{id:71,name:'基础服务'}:{...product,price:45,serviceDuration:'60 分钟',serviceMethod:'语音指导',serviceNotice:'请提前上线',serviceContent:'对局复盘',description:'<p>训练前请核对排期。</p>',salesCount:12,images:JSON.stringify([product.coverImage,'/file/training.webp'])},categoryName:options.empty?undefined:'训练'}
    }
    if(!Object.hasOwn(data,p)){errors.push('unexpected '+p);return r.abort()}
    try{await r.fulfill({json:{code:200,data:data[p]}})}finally{
      if(p==='/product/list' && u.searchParams.get('parentCategoryId')==='1' && !u.searchParams.get('categoryId'))options.staleDone?.()
    }
  })
  return {reads,check:()=>expect(errors).toEqual([])}
}
async function photo(page:Page,label:string){
  expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(page.viewportSize()!.width+1)
  if(process.env.DELTA_VISUAL_DIR){
    await mkdir(process.env.DELTA_VISUAL_DIR,{recursive:true})
    await page.screenshot({path:join(process.env.DELTA_VISUAL_DIR,'catalog-'+page.viewportSize()!.width+'-'+label+'.png'),animations:'disabled',scale:'css'})
  }
}
async function measureFlights(page:Page){
  // Capture end keyframes before cleanup; the assertions below compare them with the real, settled DOM.
  await page.evaluate(()=>{
    type Sample={kind:string;end:string;rect:number[]}
    const samples:Sample[]=[]
    Object.assign(window,{catalogFlights:samples})
    const observer=new MutationObserver(()=>{
      const image=document.querySelector<HTMLElement>('[data-shared-flight="product:71"]')
      if(!image)return
      for(const el of [image,...document.querySelectorAll<HTMLElement>('[data-product-text-flight]')]){
        const effect=el.getAnimations()[0]?.effect
        if(!(effect instanceof KeyframeEffect))continue
        const f=effect.getKeyframes().at(-1)!
        const kind=el.dataset.productTextFlight?.split(':').at(-1)??'image',end=image.dataset.sharedDirection!
        if(!samples.some(s=>s.kind===kind&&s.end===end))samples.push({kind,end,rect:[f.left,f.top,f.width,f.height].map(x=>parseFloat(String(x)))})
      }
    })
    observer.observe(document.body,{childList:true})
  })
}
async function destinations(page:Page,end:'forward'|'back'){
  await expect.poll(()=>page.evaluate(end=>(window as unknown as {catalogFlights:{end:string}[]}).catalogFlights.filter(s=>s.end===end).length,end)).toBe(3)
  await expect(page.locator('[data-shared-flight], [data-product-text-flight]')).toHaveCount(0)
  const drift=await page.evaluate(end=>{
    const samples=(window as unknown as {catalogFlights:{end:string;kind:string;rect:number[]}[]}).catalogFlights
    const media=document.querySelector('[data-shared-media="product:71"][data-shared-end="'+(end==='forward'?'hero':'card')+'"]')!
    return samples.filter(s=>s.end===end).flatMap(s=>{
      const el=s.kind==='image'?media:media.closest('[data-product-presentation]')!.querySelector('[data-product-text="'+s.kind+'"]')!
      const r=el.getBoundingClientRect()
      return [r.x,r.y,r.width,r.height].map((v,i)=>Math.abs(v-s.rect[i]!))
    })
  },end)
  expect(Math.max(...drift)).toBeLessThan(2)
}
for(const width of [320,390])test.describe(width+'px',()=>{
  test.use({viewport:{width,height:844}})
  test('慢响应先交接封面和文案，详情与返回均落到实际位置',async({page,baseURL})=>{
    const detail=gate(),iso=await isolate(page,baseURL!,{detail:detail.waiting})
    await page.goto('/catalog')
    await expect(page.locator('[data-shared-media="product:71"] img')).toHaveClass(/loaded/)
    await measureFlights(page)
    try{
      await page.getByRole('link',{name:/团队复盘/}).click()
      await expect(page.getByRole('heading',{name:card.name})).toBeVisible()
      await expect(page.getByRole('region',{name:'购买操作'})).toHaveCount(0)
      await expect(page.getByText('¥9.00',{exact:true})).toHaveCount(0)
      await destinations(page,'forward')
      const hero=page.locator('.product-cover').first(),before=await hero.boundingBox()
      expect(before!.height/before!.width).toBeCloseTo(9/16,2)
      const heading=await page.getByRole('heading',{name:card.name}).boundingBox()
      detail.release(); await expect(page.getByText('¥45.00',{exact:true})).toBeVisible()
      const after=await hero.boundingBox()
      expect(Math.abs(after!.height-before!.height)).toBeLessThan(1)
      expect(Math.abs((await page.getByRole('heading',{name:card.name}).boundingBox())!.y-heading!.y)).toBeLessThan(2)
      await photo(page,'multi-detail')
      await page.goBack();await destinations(page,'back');iso.check()
    }finally{detail.release()}
  })
  test('分类快切拒绝迟到旧列表；图片滑动与原图对应',async({page,baseURL})=>{
    const slow=gate(),settled=gate(),iso=await isolate(page,baseURL!,{category:slow.waiting,staleDone:settled.release})
    await page.goto('/catalog')
    const roots=page.getByRole('navigation',{name:'筛选分类'})
    try{
      await roots.getByRole('link',{name:'训练',exact:true}).click()
      await expect.poll(()=>iso.reads.some(r=>r.searchParams.get('parentCategoryId')==='1')).toBe(true)
      await roots.getByRole('link',{name:'排位服务'}).click()
      await expect(page.getByRole('link',{name:/排位指导/})).toBeVisible()
    }finally{slow.release()}
    await settled.waiting
    await expect(roots.getByRole('link',{name:'排位服务'})).toHaveAttribute('aria-current','true')
    await expect(page.getByRole('link',{name:/团队复盘/})).toHaveCount(0)
    await photo(page,'category-selected')
    await page.getByRole('link',{name:/排位指导/}).click()
    await expect(page.getByText('排期沟通顺畅')).toBeVisible()
    const rail=page.locator('.photo-rail')
    await rail.evaluate(el=>el.scrollTo({left:el.scrollWidth,behavior:'instant'}))
    await expect(page.locator('.photo-count')).toHaveText('2 / 2')
    await expect(page.locator('[data-shared-end=hero][data-shared-media] img')).toHaveAttribute('src','/file/training.webp')
    await page.getByRole('button',{name:'放大图库图片 1'}).click()
    const dialog=page.getByRole('dialog',{name:'商品图片预览'})
    await expect(dialog.getByRole('img')).toHaveAttribute('src','/file/training.webp')
    await page.keyboard.press('Escape');await expect(dialog).not.toBeVisible()
    await page.goBack();await expect(roots.getByRole('link',{name:'排位服务'})).toHaveAttribute('aria-current','true')
    iso.check()
  })
})
test('直达无素材商品不伪造销量、评分、服务说明或相册控制',async({page,baseURL})=>{
  const iso=await isolate(page,baseURL!,{empty:true})
  await page.goto('/products/71');await expect(page.getByRole('heading',{name:'基础服务'})).toBeVisible()
  await expect(page.getByText('暂无商品图片')).toBeVisible()
  await expect(page.getByRole('navigation',{name:'更多商品图片'})).toHaveCount(0)
  await expect(page.getByRole('region',{name:'服务信息'})).toHaveCount(0)
  await expect(page.getByText('★ —')).toHaveCount(0)
  await expect(page.getByRole('region',{name:'服务评价'}).getByText('暂无内容')).toBeVisible()
  await photo(page,'direct-empty');iso.check()
})
test('点击后立即返回并开启减弱动效，迟到拒绝不留下图片或文字覆盖层',async({page,baseURL})=>{
  const slow=gate(),iso=await isolate(page,baseURL!,{detail:slow.waiting,fail:true})
  await page.goto('/catalog')
  const card=page.getByRole('link',{name:/团队复盘/})
  try{await card.click();await expect(page).toHaveURL(/products\/71$/);await page.goBack();await expect(card).toBeVisible()}finally{slow.release()}
  await page.emulateMedia({reducedMotion:'reduce'})
  await card.click();await expect(page.getByRole('alert')).toContainText('商品不存在')
  await expect(page.getByRole('region',{name:'购买操作'})).toHaveCount(0)
  await expect(page.locator('[data-shared-flight], [data-product-text-flight]')).toHaveCount(0)
  await page.goBack();await expect(card).toBeVisible();iso.check()
})

test('共用选择器：分类排序改 URL；规格重报价、不可选项和购买目标保持一致',async({page,baseURL})=>{
  const iso=await isolate(page,baseURL!,{skus:true});await page.goto('/catalog')
  await page.getByRole('combobox',{name:'排序'}).click()
  await page.getByRole('dialog',{name:'排序'}).getByRole('option',{name:'价格从低到高'}).click()
  await expect(page).toHaveURL(/sort=price_asc/)
  await expect.poll(()=>iso.reads.some(u=>u.searchParams.get('orderBy')==='price_asc')).toBe(true)
  await page.getByRole('link',{name:/团队复盘/}).click()
  await expect(page.getByRole('link',{name:'立即购买'})).toHaveCount(0)
  await page.getByRole('combobox',{name:'选择规格'}).click()
  const menu=page.getByRole('dialog',{name:'选择规格'})
  await expect(menu.getByRole('option',{name:/售罄/})).toBeDisabled()
  await menu.getByRole('option',{name:/双人复盘/}).click()
  await expect(page.getByRole('region',{name:'商品概览'}).getByText('¥62.00',{exact:true})).toBeVisible()
  await expect(page.getByRole('link',{name:'立即购买'})).toHaveAttribute('href',/sku=81/)
  iso.check()
})

test('带子类和排序的长列表，返回保留该历史项的滚动位置',async({page,baseURL})=>{
  const iso=await isolate(page,baseURL!,{longList:true})
  await page.goto('/catalog?parent=1&category=11&sort=sales')
  const late=page.getByRole('link',{name:/团队复盘/})
  await late.scrollIntoViewIfNeeded()
  const y=await page.evaluate(()=>scrollY);expect(y).toBeGreaterThan(400)
  await late.click();await expect(page.getByRole('heading',{name:'团队复盘'})).toBeVisible()
  await page.goBack();await expect(late).toBeInViewport()
  await expect.poll(()=>page.evaluate(()=>scrollY)).toBeCloseTo(y,0)
  await expect(page.getByRole('link',{name:'进阶训练',exact:true})).toHaveAttribute('aria-current','true')
  await expect(page.getByRole('combobox',{name:'排序'})).toHaveValue('sales')
  iso.check()
})

// Read pixels from an actual Chromium screenshot, not from the input asset or CSS alone.
async function posterEdges(page:Page, selector:string){
  const samples=await page.locator(selector).evaluate((img:HTMLImageElement)=>{
    const r=img.getBoundingClientRect(),scale=Math.min(r.width/img.naturalWidth,r.height/img.naturalHeight)
    const visible=img.naturalHeight*scale,top=r.y+(r.height-visible)/2
    return [.04,.96].map(f=>[Math.round(r.x+r.width/2),Math.round(top+visible*f)])
  })
  const png=(await page.screenshot({scale:'css',animations:'disabled'})).toString('base64')
  const rgb=await page.evaluate(async({png,samples})=>{
    const img=new Image();img.src='data:image/png;base64,'+png;await img.decode()
    const canvas=document.createElement('canvas');canvas.width=img.width;canvas.height=img.height
    const ctx=canvas.getContext('2d')!;ctx.drawImage(img,0,0)
    return samples.map(([x,y])=>Array.from(ctx.getImageData(x!,y!,1,1).data.slice(0,3)))
  },{png,samples})
  for(const [i,target] of [[187,34,85],[18,102,170]].entries()){
    for(const [j,channel] of target.entries())expect(Math.abs(rgb[i]![j]!-channel)).toBeLessThan(5)
  }
}
for(const portrait of [false,true])test((portrait?'竖海报':'双人护航横幅')+'：冷开、原图、卡片进退，解码前后不跳高',async({page,baseURL})=>{
  await page.setViewportSize({width:390,height:844})
  const detail=gate(),iso=await isolate(page,baseURL!,{detail:detail.waiting,portrait})
  const kind=portrait?'portrait':'escort'
  const rail=page.locator('.photo-rail')
  let initial=0
  try{
    await page.goto('/products/71')
    await expect(rail).toBeVisible()
    initial=(await rail.boundingBox())!.height
    await expect(page.getByRole('region',{name:'购买操作'})).toHaveCount(0)
    detail.release()
    const image=page.locator('.hero-slide').first().locator('img')
    await expect(image).toHaveClass(/loaded/)
    await expect(image).toHaveCSS('object-fit','cover')
    const size=await image.evaluate((el:HTMLImageElement)=>({w:el.naturalWidth,h:el.naturalHeight,box:el.getBoundingClientRect().toJSON()}))
    expect([size.w,size.h]).toEqual(portrait?[300,600]:[837,358])
    expect(Math.abs(size.box.height-initial)).toBeLessThan(1)
    expect(size.box.height/size.box.width).toBeCloseTo(9/16,2)
    await photo(page,kind+'-cold')
    await page.getByRole('button',{name:'预览商品主图'}).click()
    const dialog=page.getByRole('dialog',{name:'商品图片预览'})
    await expect(dialog.getByRole('img')).toHaveAttribute('src',portrait?'/file/portrait.png':cover)
    await expect(dialog.getByRole('img')).toHaveCSS('object-fit','contain')
    // Measure the resting modal, not the common 0.985-scale entry animation.
    const viewport=page.viewportSize()!
    await expect.poll(async()=>{const full=await dialog.boundingBox();return full && Math.max(Math.abs(full.width-viewport.width),Math.abs(full.height-viewport.height))}).toBeLessThanOrEqual(1)
    if(process.env.DELTA_VISUAL_DIR)await writeFile(join(process.env.DELTA_VISUAL_DIR,kind+'-metrics.json'),JSON.stringify({
      natural:[size.w,size.h],frame:[size.box.width,size.box.height],beforeDataHeight:initial,
      fit:'cover',frameRatio:size.box.width/size.box.height,preview:await dialog.boundingBox()
    },null,2))

    if(portrait)await posterEdges(page,'dialog[open] .stage img')
    await photo(page,kind+'-fullscreen')
    await page.keyboard.press('Escape');await expect(dialog).not.toBeVisible()
    // New document clears the in-memory detail cache; origin is the actual catalog card.
    await page.goto('/catalog');await expect(page.locator('[data-shared-end=card] img')).toHaveClass(/loaded/)
    await measureFlights(page);await page.getByRole('link',{name:/团队复盘/}).click()
    await destinations(page,'forward');expect(Math.abs((await rail.boundingBox())!.height-initial)).toBeLessThan(1)
    await photo(page,kind+'-card-entry')
    await page.goBack();await destinations(page,'back')
    await expect(page.getByRole('link',{name:/团队复盘/})).toBeVisible()
    iso.check()
  }finally{detail.release()}
})

test('冷开商品：入口脚本未执行、等待接口、宽图解码使用同一画幅',async({page,baseURL})=>{
  const app=gate(),detail=gate(),iso=await isolate(page,baseURL!,{detail:detail.waiting})
  await page.setViewportSize({width:390,height:844})
  await page.route(u=>u.origin===baseURL && (/^\/assets\/index-[^/]+\.js$/.test(u.pathname)||u.pathname==='/src/main.ts'),
    async r=>{await app.waiting;await r.continue()})
  try{
    await page.goto('/products/71',{waitUntil:'commit'})
    const skeleton=page.locator('#boot-pending .sk-cover')
    await expect(skeleton).toBeVisible()
    const boot=(await skeleton.boundingBox())!
    app.release()
    const rail=page.locator('.photo-rail');await expect(rail).toBeVisible()
    const pending=(await rail.boundingBox())!
    detail.release();await expect(page.locator('.hero-slide:first-child img')).toHaveClass(/loaded/)
    const shown=(await rail.boundingBox())!
    if(process.env.DELTA_VISUAL_DIR){
      await mkdir(process.env.DELTA_VISUAL_DIR,{recursive:true})
      await writeFile(join(process.env.DELTA_VISUAL_DIR,'cold-entry-shapes.json'),JSON.stringify({boot,pending,shown},null,2))
    }
    for(const b of [boot,pending,shown])expect(b.width/b.height).toBeCloseTo(16/9,1)
    expect(Math.abs(pending.height-shown.height)).toBeLessThan(1)
    iso.check()
  }finally{app.release();detail.release()}
})

for(const width of [390,440])test('竖海报实际位图逐帧连续、不叠加两种裁切 · '+width,async({page,baseURL})=>{
  await page.setViewportSize({width,height:844});await isolate(page,baseURL!,{portrait:true})
  await page.goto('/catalog')
  await expect(page.locator('[data-shared-end=card] img').first()).toHaveClass(/loaded/)
  await traceFlight(page,'product:71',()=>page.getByRole('link',{name:/团队复盘/}).click(),'product-'+width+'-in')
  await traceFlight(page,'product:71',()=>page.goBack(),'product-'+width+'-out')
})
