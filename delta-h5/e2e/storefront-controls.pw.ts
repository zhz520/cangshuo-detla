import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect,type Page,type Route } from '@playwright/test'
import { fixtureApi,test } from './apiFixture'
const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
async function start(page:Page){
  const state={enabled:true,stock:1,licensed:true,layout:'list',price:'30.00',ordered:[] as unknown[]}
  await page.addInitScript(()=>{const k='delta-h5:session:'+location.host+':user';if(!localStorage.getItem(k))localStorage.setItem(k,'fixture-a')})
  await fixtureApi(page,r=>{
    const url=new URL(r.request().url()),p=url.pathname
    const site={order_purchase_enabled:String(state.enabled),order_contact_purchase_enabled:String(!state.enabled)}
    if(p==='/api/public/bootstrap')return ok(r,homeBootstrap({site}))
    if(p.endsWith('/config/site'))return ok(r,site)
    if(p.endsWith('/user/profile'))return ok(r,{id:r.request().headers().authorization==='Bearer fixture-a'?5:8,nickname:'测试账号'})
    if(p.endsWith('/app/product/11')||p.endsWith('/product/11'))return ok(r,{id:11,name:'验收商品',serviceDuration:'30–60 分钟',serviceMethod:'游戏内组队',serviceNotice:'按时上线',coverImage:'/static/images/home-hero-operator.jpg',images:'/file/gallery-1.jpg'})
    if(p.endsWith('/app/players/9'))return ok(r,{id:9,nickname:'可预约打手',canOrder:true})
    if(p.endsWith('/app/players'))return ok(r,{records:[{id:9,nickname:'可预约打手',gameLevel:'金牌',levelName:'护航',canOrder:true,isOnline:1}],pages:1})
    if(p.endsWith('/app/players/layout'))return ok(r,{layout:state.layout,licensed:state.licensed})
    if(p.endsWith('/app/players/categories'))return ok(r,[{id:5,name:'护航组'}])
    if(p.endsWith('/product/11/skus'))return ok(r,{required:true,items:[{id:3,price:state.price,name:'双人',stock:state.stock}]})
    if(p.endsWith('/order/quote')){expect(url.searchParams.get('skuId')).toBe('3');return ok(r,{amount:state.price,productId:11,skuId:3})}
    if(p.endsWith('/api/order')&&r.request().method()==='POST'){state.ordered.push(r.request().postDataJSON());return ok(r,{id:18})}
    if(p.endsWith('/order/18'))return ok(r,{id:18,status:'PENDING_PAYMENT',amount:state.price})
    return ok(r,[])
  })
  await page.route('**/api/app/product/11/skus',r=>ok(r,{required:true,items:[{id:3,price:state.price,name:'双人',stock:state.stock}]}))
  return state
}
test('购物车只保存购买意向：当前账号与规格隔离，重新报价确认后才清理',async({page})=>{
  const state=await start(page)
  await page.goto('/products/11')
  const drawer=page.getByRole('dialog',{name:'购物车'})
  await page.getByRole('button',{name:'购物车',exact:true}).click()
  await expect(drawer.getByRole('button',{name:'当前不可加入'})).toBeDisabled()
  await drawer.getByRole('button',{name:'关闭'}).click()
  await page.getByLabel('选择规格').selectOption('3')
  await page.getByRole('button',{name:'购物车',exact:true}).click()
  await drawer.getByRole('button',{name:'加入当前商品'}).click()
  await expect(drawer.getByRole('button',{name:'已加入购物车'})).toBeDisabled()
  expect(state.ordered).toHaveLength(0)
  const cartStorage='delta-h5:cart:u:5'
  await page.evaluate(key=>{
    const rows=JSON.parse(sessionStorage.getItem(key)!)
    Object.assign(rows[0],{price:'0.01',token:'fixture-secret',cover:'https://example.invalid/image?token=fixture-secret'})
    sessionStorage.setItem(key,JSON.stringify(rows))
  },cartStorage)
  await page.evaluate(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','fixture-b'));await page.reload()
  await page.getByRole('button',{name:'购物车',exact:true}).click()
  await expect(drawer.getByText('购物车还是空的')).toBeVisible()
  await page.evaluate(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','fixture-a'));await page.reload()
  await page.getByRole('button',{name:'购物车',exact:true}).click()
  state.enabled=false;await page.reload();await page.getByRole('button',{name:'购物车',exact:true}).click()
  await expect(drawer.getByRole('button',{name:'购买已暂停'})).toBeDisabled();await expect(drawer.getByRole('link',{name:'去结算'})).toHaveCount(0)
  state.enabled=true;await page.reload();await page.getByRole('button',{name:'购物车',exact:true}).click()
  expect(await page.evaluate(key=>JSON.parse(sessionStorage.getItem(key)!),cartStorage)).toEqual([
    {product:'11',sku:'3',player:'',title:'验收商品',spec:'双人',qty:1,cover:''},
  ])
  await drawer.getByRole('link',{name:'去结算'}).click()
  await expect(page.getByText('应付金额 ¥30.00')).toBeVisible()
  state.price='32.00';await page.getByRole('button',{name:'提交订单'}).click()
  await expect(page.getByRole('alert')).toContainText('价格已变化');expect(state.ordered).toHaveLength(0)
  expect(await page.evaluate(key=>JSON.parse(sessionStorage.getItem(key)!).length,cartStorage)).toBe(1)
  await page.getByRole('button',{name:'提交订单'}).click()
  await expect(page).toHaveURL(/\/orders\/18\/pay$/)
  expect(state.ordered).toEqual([{productId:'11',skuId:'3',amount:'32.00',quantity:1,extraFields:{}}])
  await page.goto('/products/11');await page.getByRole('button',{name:'购物车',exact:true}).click()
  await expect(drawer.getByText('购物车还是空的')).toBeVisible()
})
test('商品图片预览可前后翻、Esc 退出；三项后台说明独立展示',async({page})=>{
  await start(page)
  await page.route('**/file/gallery-1.jpg',r=>r.fulfill({path:'public/static/images/home-hero-operator.jpg',contentType:'image/jpeg'}))
  await page.goto('/products/11');await expect(page.getByText('30–60 分钟')).toBeVisible()
  await expect(page.getByText('游戏内组队')).toBeVisible();await expect(page.getByText('按时上线')).toBeVisible()
  await page.getByRole('button',{name:'预览商品主图'}).click()
  const viewer=page.getByRole('dialog',{name:'商品图片预览'})
  await expect(viewer.getByRole('img')).toHaveAttribute('src','/static/images/home-hero-operator.jpg')
  await viewer.getByRole('button',{name:'下一张'}).click();await expect(viewer.getByRole('img')).toHaveAttribute('src','/file/gallery-1.jpg')
  await page.keyboard.press('ArrowLeft');await expect(viewer.getByText('1 / 2')).toBeVisible()
  await page.keyboard.press('Escape');await expect(viewer).not.toBeVisible()
})
test('列表遵从租户版式和购买策略；搜索与预约不互串',async({page})=>{
  const state=await start(page)
  await page.goto('/players');await expect(page.locator('.roster')).toHaveAttribute('data-layout','list')
  await expect(page.getByRole('link',{name:'预约',exact:true})).toHaveAttribute('href','/players/9?book=1')
  await page.context().setOffline(true)
  await expect(page.locator('.roster')).toHaveAttribute('data-layout','grid')
  await page.context().setOffline(false)
  await expect(page.locator('.roster')).toHaveAttribute('data-layout','list')
  await page.getByRole('button',{name:'护航组'}).click();await expect(page).toHaveURL(/level=5/)
  state.enabled=false;state.layout='compact';await page.reload()
  await expect(page.locator('.roster')).toHaveAttribute('data-layout','compact')
  await expect(page.getByRole('button',{name:'咨询'})).toBeVisible();await expect(page.getByRole('link',{name:'预约',exact:true})).toHaveCount(0)
  await page.goto('/players/9');await expect(page.getByRole('heading',{name:'可预约打手'})).toBeVisible();await expect(page.getByRole('link',{name:'指定此打手购买'})).toHaveCount(0)
  await page.goto('/players');state.licensed=false;await page.reload();await expect(page.locator('.roster')).toHaveAttribute('data-layout','grid')
})


test('未设封面的商品用首张图库图；保留已配置的 HTTPS 图和第十二张图',async({page})=>{
  await start(page)
  const images=Array.from({length:12},(_,i)=>'/file/gallery-'+i+'.jpg')
  images[0]='https://catalog-fixture.invalid/gallery.jpg'
  const graphic={path:'public/static/images/home-hero-operator.jpg',contentType:'image/jpeg'}
  await page.route(images[0]!,r=>r.fulfill(graphic));await page.route('**/file/gallery-*.jpg',r=>r.fulfill(graphic))
  await page.route('**/api/app/product/11',r=>ok(r,{id:11,name:'多图商品',images:JSON.stringify(images)}))
  await page.goto('/products/11');await page.getByRole('button',{name:'预览商品主图'}).click()
  const dialog=page.getByRole('dialog',{name:'商品图片预览'})
  await expect(dialog.getByRole('img')).toHaveAttribute('src',images[0]!)
  await page.keyboard.press('Escape')
  await page.getByRole('button',{name:'预览商品图片 11',exact:true}).click()
  await expect(dialog.getByRole('img')).toHaveAttribute('src',images[11]!)
})

test('底栏未读随角色隔离，切换商城 Tab 不重复读取',async({page})=>{
  await start(page)
  const reads:string[]=[]
  await page.route('**/api/workbench/summary',r=>{reads.push(r.request().headers().authorization??'');return ok(r,{systemUnread:1,chatUnread:3})})
  await page.goto('/');const nav=page.getByRole('navigation',{name:'主导航'})
  await expect(nav.getByRole('link',{name:'消息',exact:true})).toHaveAccessibleDescription('有未读会话消息')
  await nav.getByRole('link',{name:'分类',exact:true}).click();await nav.getByRole('link',{name:'打手',exact:true}).click()
  await expect(nav.locator('.tab-badge')).toHaveText('3')
  expect(reads).toEqual(['Bearer fixture-a'])
  await page.goto('/products/11');await expect(page.locator('.tab-badge')).toHaveCount(0)
})

test('已配置的内置横幅只展示图片；后台标题不叠字，真实跳转保留',async({page})=>{
  await start(page)
  await page.route('**/api/public/bootstrap',r=>ok(r,homeBootstrap({
    site:{site_name:'测试演示站',order_purchase_enabled:'true'},
    banners:[{id:9,title:'测试服务商城',subtitle:'陪玩与护航',buttonText:'立即体验',imageUrl:'/static/images/home-hero-operator.jpg',linkType:'product',linkValue:'11'}],
  })))
  await page.goto('/')
  const hero=page.locator('.banner').first()
  await expect(hero.getByText('测试演示站',{exact:true})).toHaveCount(0)
  await expect(hero.getByText('测试服务商城',{exact:true})).toHaveCount(0)
  await expect(hero.getByText('立即体验',{exact:true})).toHaveCount(0)
  await expect(hero.getByRole('link')).toHaveAttribute('href','/products/11')
  await expect(page.locator('.storefront-hero>.brand')).toHaveCount(0)
  await hero.getByRole('link').click()
  await expect(page).toHaveURL(/\/products\/11$/)
})

for(const response of ['tenant','empty','error'] as const){
  test('冷开首页按横幅结果加载图片：'+response,async({page})=>{
    let release!:()=>void,defaultRequests=0,tenantRequests=0,writes=0,bootstrapReads=0
    const stale:string[]=[]
    const held=new Promise<void>(resolve=>{release=resolve})
    page.on('request',req=>{
      const p=new URL(req.url()).pathname
      if(p==='/static/images/home-hero-operator.jpg')defaultRequests++
      if(p==='/static/images/wallet-landscape.webp')tenantRequests++
      if(p.startsWith('/api/')&&req.method()!=='GET')writes++
    })
    await fixtureApi(page,async r=>{
      const path=new URL(r.request().url()).pathname
      if(path==='/api/public/bootstrap'){
        expect(r.request().method()).toBe('GET');expect(r.request().headers().authorization).toBeUndefined()
        bootstrapReads++
        await held
        if(response==='error' && bootstrapReads===1)return r.fulfill({status:503,json:{code:503,msg:'首页读取暂不可用'}})
        return ok(r,homeBootstrap({site:{site_name:'测试店铺'},banners:response==='tenant'
          ?[{id:2,imageUrl:'/static/images/wallet-landscape.webp',title:'租户活动',linkType:'product',linkValue:'3'}]:[]}))
      }
      if(['/api/system/config/site','/api/system/banner/active','/api/product/category/tree','/api/product/recommend'].includes(path)){
        stale.push(path);return r.abort()
      }
      return ok(r,path==='/api/app/display/purchase-feed'?{enabled:false,items:[]}:[])
    })
    try{
      await page.goto('/')
      const entry=page.locator('a.fallback-banner')
      await expect(entry).toHaveAttribute('href','/catalog')
      await expect(entry).toHaveAccessibleName('浏览服务分类')
      await expect(entry).toHaveText('')
      await expect(entry.locator('img,h2')).toHaveCount(0)
      await entry.click({trial:true})
      const reserved=await entry.boundingBox()
      expect(reserved).not.toBeNull()
      // Wait for CSS background computation, not a request count sampled before paint.
      expect(await entry.evaluate(el=>getComputedStyle(el).backgroundImage)).not.toContain('home-hero-operator')
      expect(defaultRequests).toBe(0)
      release()
      if(response==='tenant'){
        const custom=page.getByRole('link',{name:'租户活动'})
        await expect(custom).toHaveAttribute('href','/products/3')
        await expect.poll(()=>tenantRequests).toBe(1);expect(defaultRequests).toBe(0)
        const displayed=await custom.boundingBox()
        expect(displayed).not.toBeNull()
        expect(Math.abs(displayed!.height-reserved!.height),'真实轮播到达不能推走搜索栏和首张卡').toBeLessThan(1)
      }else{
        if(response==='error'){
          const retry=page.getByRole('alert').getByRole('button',{name:/重试|重新加载/})
          await expect(retry).toBeVisible();expect(bootstrapReads).toBe(1)
          await retry.click()
          await expect(retry).toHaveCount(0)
        }
        await expect.poll(()=>defaultRequests).toBe(1)
        await expect(entry).toHaveAttribute('href','/catalog')
      }
      expect(writes).toBe(0);expect(stale).toEqual([])
      expect(bootstrapReads).toBe(response==='error'?2:1)
    }finally{release()}
  })
}
