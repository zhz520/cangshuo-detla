import { expect,test } from '@playwright/test'

const heavy='source-han-sans-heavy'
const families:Record<string,string>={'lxgw-wenkai':'DeltaScript',[heavy]:'DeltaHeavy'}

// Real same-origin WOFF2 and rendered glyphs; only tenant business data is synthetic.
for (const width of [320,390]) test('font selection, refresh hint and reset at '+width+'px',async({page,context})=>{
  await page.setViewportSize({width,height:844})
  let choice='system'
  const requests:string[]=[]
  page.on('request',req=>{if(req.resourceType()==='font'||req.url().includes('/static/site-fonts/'))requests.push(req.url())})
  await page.route('**/api/**',async route=>{
    const url=new URL(route.request().url()), path=url.pathname
    const site={site_name:'电竞首页',age_confirmation_enabled:'false',site_font_family:choice}
    const data=path==='/api/public/bootstrap'?{site,categories:[],banners:[],products:[{id:51,name:'服务订单',price:'128.50'},{id:52,name:'杭州市',price:'28.50'}]}:
      path.endsWith('/config/site')?(url.searchParams.has('view')?{age_confirmation_enabled:'false'}:site):
      path.endsWith('/config/theme')?{id:'default',userSwitchEnabled:'false'}:
      path.endsWith('/purchase-feed')?{enabled:false,items:[]}:
      path.endsWith('/flash-sale/home')?{serverNow:Date.now(),items:[]}:[]
    await route.fulfill({json:{code:200,data}})
  })
  const session=await context.newCDPSession(page)
  await session.send('Network.enable')
  await session.send('Network.setCacheDisabled',{cacheDisabled:true})
  await session.send('DOM.enable');await session.send('CSS.enable')
  for(choice of ['system','lxgw-wenkai','system',heavy,'system']){
    requests.length=0
    await page.goto('/')
    const product=page.getByText('服务订单',{exact:true}).first()
    await expect(product).toBeVisible()
    await expect(page.locator('html')).toHaveAttribute('data-site-font',choice)
    await page.evaluate(()=>document.fonts.ready)
    const transfers=await page.evaluate(()=>performance.getEntriesByType('resource')
      .map(e=>e as PerformanceResourceTiming).filter(e=>e.name.includes('/static/site-fonts/DeltaHeavy-'))
      .map(e=>({file:new URL(e.name).pathname,transfer:e.transferSize,body:e.encodedBodySize})))
    console.log(width,choice,'Heavy transfers:',JSON.stringify(transfers))
    if(choice!==heavy){
      expect(transfers).toEqual([])
      expect(requests.filter(url=>url.includes('DeltaHeavy'))).toEqual([])
    }
    if(choice==='system'){
      expect(await product.evaluate(el=>getComputedStyle(el).fontFamily)).not.toMatch(/Delta(Script|Heavy)/)
      expect(requests).toEqual([])
      continue
    }
    const family=families[choice], prefix='/static/site-fonts/'+family+'-'
    expect(requests.some(url=>new URL(url).pathname===prefix+'core.woff2')).toBe(true)
    for(const raw of requests){
      const url=new URL(raw);expect(url.origin).toBe(new URL(page.url()).origin)
      expect([prefix+'core.woff2',prefix+'common.woff2']).toContain(url.pathname)
    }
    if(choice===heavy){
      const core=transfers.filter(e=>e.file===prefix+'core.woff2')
      expect(core).toHaveLength(1);expect(core[0].transfer).toBeGreaterThan(0)
      expect(core[0].body).toBeGreaterThan(0);expect(core[0].body).toBeLessThan(64*1024)
    }
    await product.evaluate(el=>el.setAttribute('data-font-probe',''))
    const {root}=await session.send('DOM.getDocument'),{nodeId}=await session.send('DOM.querySelector',{nodeId:root.nodeId,selector:'[data-font-probe]'})
    const {fonts}=await session.send('CSS.getPlatformFontsForNode',{nodeId})
    expect(fonts.some(f=>f.isCustomFont&&f.familyName===family&&f.glyphCount>=4)).toBe(true)
    if(choice===heavy){
      // Verify the actual weight-900 face independently of the product title's design weight.
      await product.evaluate(el=>(el as HTMLElement).style.fontWeight='900')
      await page.evaluate(()=>document.fonts.ready)
      expect(await product.evaluate(el=>getComputedStyle(el).fontWeight)).toBe('900')
      const faces=await page.evaluate(()=>Array.from(document.fonts)
        .filter(face=>face.family.replaceAll('"','')==='DeltaHeavy'&&face.status==='loaded').map(face=>face.weight))
      expect(faces).toContain('900')
      expect(faces.every(weight=>weight==='900')).toBe(true)
      const drawn=await session.send('CSS.getPlatformFontsForNode',{nodeId})
      expect(drawn.fonts.some(f=>f.isCustomFont&&f.familyName==='DeltaHeavy'&&f.glyphCount>=4)).toBe(true)
      console.log(width,'weight-900 glyph provider:',drawn.fonts)
      // These characters are absent from core; verify the smaller common subset renders them.
      const commonProduct=page.getByText('杭州市',{exact:true}).first()
      await expect(commonProduct).toBeVisible()
      await commonProduct.evaluate(el=>el.setAttribute('data-common-font-probe',''))
      await page.evaluate(()=>document.fonts.ready)
      const {nodeId:commonNode}=await session.send('DOM.querySelector',{nodeId:root.nodeId,selector:'[data-common-font-probe]'})
      const commonGlyphs=await session.send('CSS.getPlatformFontsForNode',{nodeId:commonNode})
      expect(commonGlyphs.fonts.some(f=>f.isCustomFont&&f.familyName==='DeltaHeavy'&&f.glyphCount===3)).toBe(true)
      expect(transfers.some(e=>e.file===prefix+'common.woff2'&&e.body>0)).toBe(true)
    }
    // Hold modules: the shell remembers the choice, but a stale hint alone may not fetch.
    const intercept=(route:import('@playwright/test').Route)=>route.abort()
    await page.route(/\/assets\/.*\.js$|\/src\/main\.ts/,intercept)
    requests.length=0
    await page.reload({waitUntil:'domcontentloaded'})
    await expect(page.locator('html')).toHaveAttribute('data-site-font',choice)
    await page.evaluate(()=>document.fonts.ready)
    expect(await page.locator('html').evaluate(el=>getComputedStyle(el).fontFamily)).not.toContain(family)
    expect(requests).toEqual([])
    await page.unroute(/\/assets\/.*\.js$|\/src\/main\.ts/,intercept)
  }
  await session.detach()
})
