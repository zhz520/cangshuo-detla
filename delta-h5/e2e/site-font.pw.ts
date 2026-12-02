import { expect,test } from '@playwright/test'

// Real same-origin WOFF2 and rendered glyphs; only tenant business data is synthetic.
for (const width of [320,390]) test('font selection, refresh hint and reset at '+width+'px',async({page,context})=>{
  await page.setViewportSize({width,height:844})
  let choice='system'
  const requests:string[]=[]
  page.on('request',req=>{if(req.resourceType()==='font')requests.push(req.url())})
  await page.route('**/api/**',async route=>{
    const url=new URL(route.request().url()), path=url.pathname
    const site={site_name:'电竞首页',age_confirmation_enabled:'false',site_font_family:choice}
    const data=path==='/api/public/bootstrap'?{site,categories:[],banners:[],products:[{id:51,name:'服务订单',price:'128.50'}]}:
      path.endsWith('/config/site')?(url.searchParams.has('view')?{age_confirmation_enabled:'false'}:site):
      path.endsWith('/config/theme')?{id:'default',userSwitchEnabled:'false'}:
      path.endsWith('/purchase-feed')?{enabled:false,items:[]}:[]
    await route.fulfill({json:{code:200,data}})
  })
  for(choice of ['system','lxgw-wenkai','system']){
    requests.length=0
    await page.goto('/')
    const product=page.getByText('服务订单',{exact:true}).first()
    await expect(product).toBeVisible()
    await expect(page.locator('html')).toHaveAttribute('data-site-font',choice)
    await page.evaluate(()=>document.fonts.ready)
    if(choice==='system'){
      // On a cold start the default makes no font request at all. A reset from a warm
      // hint can use the old cached face until the current public response arrives.
      expect(await product.evaluate(el=>getComputedStyle(el).fontFamily)).not.toContain('DeltaScript')
      if(!await page.evaluate(()=>sessionStorage.getItem('font-probe')))expect(requests).toEqual([])
      continue
    }
    await page.evaluate(()=>sessionStorage.setItem('font-probe','1'))
    expect(requests.length).toBeGreaterThan(0)
    for(const raw of requests){const url=new URL(raw);expect(url.origin).toBe(new URL(page.url()).origin);expect(url.pathname).toMatch(/^\/static\/site-fonts\/DeltaScript-(core|common)\.woff2$/)}
    const session=await context.newCDPSession(page)
    await product.evaluate(el=>el.setAttribute('data-font-probe',''))
    await session.send('DOM.enable');await session.send('CSS.enable')
    const {root}=await session.send('DOM.getDocument'),{nodeId}=await session.send('DOM.querySelector',{nodeId:root.nodeId,selector:'[data-font-probe]'})
    const {fonts}=await session.send('CSS.getPlatformFontsForNode',{nodeId})
    expect(fonts.some(f=>f.isCustomFont&&f.familyName==='DeltaScript'&&f.glyphCount>=4)).toBe(true)
    await session.detach()
    // Hold all modules on the next navigation: the classic warm hint must run without Vue.
    const intercept=(route:import('@playwright/test').Route)=>route.abort()
    await page.route(/\/assets\/.*\.js$|\/src\/main\.ts/,intercept)
    await page.reload({waitUntil:'domcontentloaded'})
    await expect(page.locator('html')).toHaveAttribute('data-site-font',choice)
    await page.unroute(/\/assets\/.*\.js$|\/src\/main\.ts/,intercept)
  }
})
