// Compare two already-built local bundles. Node/Playwright/Chrome, no accounts or live APIs.
import assert from 'node:assert/strict'
import {resolve} from 'node:path'
import {artifactDigest} from './check-entry-budget.mjs'
import {preview} from 'vite'
import {chromium} from '@playwright/test'
const dirs=process.argv.slice(2)
assert.equal(dirs.length,2,'node scripts/entry-benchmark.mjs <base-dist> <candidate-dist>')
const servers=[],samples=[[],[]],hashes=[],ports=[18921,18922]
const slow=process.env.DELTA_ENTRY_PROFILE==='constrained'
const tenantBanner=process.env.DELTA_ENTRY_BANNER==='tenant'
const runs=9
let browser
try{
  for(let i=0;i<2;i++){
    const outDir=resolve(dirs[i])
    hashes.push(await artifactDigest(outDir))
    servers.push(await preview({configFile:false,logLevel:'error',build:{outDir},preview:{host:'127.0.0.1',port:ports[i],strictPort:true}}))
  }
  browser=await chromium.launch({executablePath:process.env.DELTA_CHROMIUM_PATH})
  for(let run=0;run<runs;run++) for(const i of run%2?[1,0]:[0,1]){
    const origin='http://127.0.0.1:'+ports[i]
    const ctx=await browser.newContext({viewport:{width:390,height:844},isMobile:true,deviceScaleFactor:1,serviceWorkers:'block'})
    try{
      const page=await ctx.newPage(),errors=[]
      let fallbackImageGets=0,tenantImageGets=0
      const homeReads={}
      page.on('pageerror',e=>errors.push(e.name))
      page.on('request',r=>{
        const path=new URL(r.url()).pathname
        if(path==='/static/images/home-hero-operator.jpg')fallbackImageGets++
        if(path==='/static/images/wallet-landscape.webp')tenantImageGets++
        if(path.startsWith('/api/'))homeReads[path]=(homeReads[path]??0)+1
      })
      if(slow){
        const cdp=await ctx.newCDPSession(page)
        await cdp.send('Network.enable')
        await cdp.send('Network.emulateNetworkConditions',{offline:false,latency:50,downloadThroughput:200000,uploadThroughput:100000})
        await cdp.send('Emulation.setCPUThrottlingRate',{rate:3})
      }
      await page.addInitScript(()=>{
        window.layoutShifts=[]
        new PerformanceObserver(l=>{for(const e of l.getEntries())if(!e.hadRecentInput)window.layoutShifts.push(e.value)}).observe({type:'layout-shift',buffered:true})
      })
      await page.route('**/*',async r=>{
        const {pathname,origin:o}=new URL(r.request().url())
        if(o!==origin)return r.abort()
        if(!pathname.startsWith('/api/'))return r.continue()
        assert.equal(r.request().method(),'GET')
        if(pathname.endsWith('/public/bootstrap')){
          if(tenantBanner)await new Promise(r=>setTimeout(r,180))
          return r.fulfill({json:{code:200,data:{site:{age_confirmation_enabled:'false',site_name:'本地体验'},categories:[],
            banners:tenantBanner?[{id:2,imageUrl:'/static/images/wallet-landscape.webp',title:'租户横幅',linkType:'none'}]:[],
            products:[{id:3,name:'首屏测试服务',price:'1.00'}]}}})
        }
        if(tenantBanner && pathname.endsWith('/banner/active')){
          await new Promise(r=>setTimeout(r,180))
          return r.fulfill({json:{code:200,data:[{id:2,imageUrl:'/static/images/wallet-landscape.webp',title:'租户横幅',linkType:'none'}]}})
        }
        const data=pathname.endsWith('/config/site')?{age_confirmation_enabled:'false',site_name:'本地体验'}:
          pathname.endsWith('/config/theme')?{id:'default'}:
          /\/product\/(list|recommend)$/.test(pathname)?{records:[{id:3,name:'首屏测试服务',price:'1.00'}],pages:1}:[]
        return r.fulfill({json:{code:200,data}})
      })
      await page.goto(origin,{waitUntil:'commit'})
      const result=await page.evaluate(async()=>{
        let contentMs,hitMs
        for(let n=0;n<600;n++){
          await new Promise(requestAnimationFrame)
          const card=[...document.querySelectorAll('#content a[href="/products/3"]')].find(el=>el.textContent.includes('首屏测试服务')&&el.getBoundingClientRect().height>0)
          if(!card)continue
          contentMs??=performance.now()
          const b=card.getBoundingClientRect(), y=(Math.max(0,b.top)+Math.min(innerHeight,b.bottom))/2
          if(card.contains(document.elementFromPoint(b.x+b.width/2,y))){hitMs=performance.now();break}
        }
        if(hitMs==null)throw Error('Home service never rendered')
        // Fixed observation window after the first frame with the real fixture result.
        await new Promise(r=>setTimeout(r,500))
        const resources=performance.getEntriesByType('resource')
        const js=resources.filter(e=>new URL(e.name).pathname.endsWith('.js'))
        const end=(path,query)=>resources.find(e=>{const u=new URL(e.name);return u.pathname===path&&(!query||u.searchParams.get('view')===query)})?.responseEnd
        return {contentMs,hitMs,jsDecodedBytes:js.reduce((n,e)=>n+e.decodedBodySize,0),noticeRendererGets:js.filter(e=>/\/richText-/.test(e.name)).length,
          jsEncodedBytes:js.reduce((n,e)=>n+e.encodedBodySize,0),
          agePolicyEnd:end('/api/system/config/site','age-confirmation'),productResponseEnd:end('/api/public/bootstrap')??end('/api/product/recommend'),fcp:performance.getEntriesByName('first-contentful-paint')[0]?.startTime ?? null,
          shiftSum:window.layoutShifts.reduce((a,b)=>a+b,0),scripts:performance.getEntriesByType('resource').filter(x=>x.name.includes('/assets/')&&new URL(x.name).pathname.endsWith('.js')).length}
      })
      Object.assign(result,{fallbackImageGets,tenantImageGets,bootstrapGets:homeReads['/api/public/bootstrap']??0})
      if(result.bootstrapGets){
        assert.equal(result.bootstrapGets,1)
        for(const path of ['/api/product/recommend','/api/system/banner/active','/api/product/category/tree'])assert.equal(homeReads[path]??0,0,path)
        assert.equal(homeReads['/api/system/config/site'],1,'only the independent age policy on cold home')
      }
      if(tenantBanner)assert(tenantImageGets>0,'Tenant artwork must be requested')
      assert.deepEqual(errors,[]);assert.notEqual(result.fcp,null)
      assert(result.jsDecodedBytes>0 && result.agePolicyEnd>0 && result.productResponseEnd>0)
      await page.locator('#content a[href="/products/3"]').first().click()
      await page.waitForURL('**/products/3')
      samples[i].push(result)
    }finally{await ctx.close()}
  }
  // Outside all timed trials: don't sign a run if either served directory changed.
  for(const [i,d] of dirs.entries()) assert.deepEqual(await artifactDigest(resolve(d)),hashes[i],'dist changed during measurement')
  const median=a=>[...a].sort((x,y)=>x-y)[Math.floor(runs/2)]
  console.log(JSON.stringify({browser:browser.version(),width:390,height:844,trials:runs,banner:tenantBanner?'local tenant banner, 180ms API delay':'empty',profile:slow?'CDP 50ms, 200kB/s down, 3x CPU':'loopback',
    method:'Alternating cold contexts. Vite preview and read-only fixtures on loopback. Content is the first rAF with a nonempty product card; hitMs requires its visible center to pass hit testing; a real click then opens detail. jsDecodedBytes is uncompressed script bytes observed through the fixed window, not transferred bytes. Neither metric is LCP. shiftSum is a short-window sum, not field CLS.',
    bundles:dirs.map((dir,i)=>({dir,...hashes[i],samples:samples[i],median:Object.fromEntries(Object.keys(samples[i][0]).map(k=>[k,median(samples[i].map(r=>r[k]))]))}))},null,2))
}finally{await browser?.close();for(const s of servers)await s.close()}
