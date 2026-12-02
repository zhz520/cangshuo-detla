// Local production-artifact behavior proof; NOT a latency benchmark or a tenant gateway.
import assert from 'node:assert/strict'
import {createServer} from 'node:http'
import path from 'node:path'
import {createHash} from 'node:crypto'
import {readFile,writeFile,mkdir} from 'node:fs/promises'
import {pathToFileURL} from 'node:url'
import {chromium,expect} from '@playwright/test'
const output=path.resolve(process.env.SSR_PROOF_DIR||process.env.TEMP,'home-behavior')
if(!/^D:[\\/]/i.test(output))throw Error('D-only proof directory required')
await mkdir(output,{recursive:true})
const artifacts=path.resolve(process.env.SSR_ARTIFACT_DIR||'.'),dist=path.join(artifacts,'dist')
const {renderHome}=await import(pathToFileURL(path.join(artifacts,'dist-ssr/entry-server.mjs')).href)
const template=await readFile(path.join(dist,'index.html'),'utf8')
let photo='/static/images/home-hero-operator.jpg'
const boot=(name='本地首卡',price=71)=>({site:{age_confirmation_enabled:'false',site_name:'本地商店'},categories:[{id:2,name:'测试分类'}],banners:[],products:[{id:3,name,price,coverImage:photo}]})
const render=(b,publicOrigin)=>renderHome({template,bootstrap:b,publicOrigin})
let done=[],fail
function pass(name,detail={}){done.push({name,...detail});console.log('PASS',name)}
for(const b of [null,{...boot(),products:null},{...boot(),site:{}},{...boot(),site:{age_confirmation_enabled:'true'}},{...boot(),products:[{id:0,name:'无效'}]}])await assert.rejects(render(b))
for(const media of ['https://store.invalid/image?token=secret','//outside.invalid/image','https://name:secret@store.invalid/a']){const b=boot();b.products[0].coverImage=media;await assert.rejects(render(b))}
pass('renderer rejects ambiguous or invalid inputs and private asset links')
const secret='EXCLUDED_TEST_FIELD',note='</script><tag>&$&\u2028本地'
const hostile=boot(note);hostile.site.internal_setting=secret;hostile.products[0].private_field=secret
const sx=await render(hostile);assert(!sx.includes(secret));const sj=sx.match(/id="delta-home-state">([\s\S]*?)<\/script>/)[1];assert(!/[<>&\u2028]/u.test(sj));assert.equal(JSON.parse(sj).products[0].name,note)
const docs=await Promise.all(Array.from({length:8},(_,i)=>render(boot('不同租户-'+i,50+i))))
for(const [i,doc] of docs.entries())for(let k=0;k<8;k++)assert.equal(doc.includes('不同租户-'+k),i===k)
pass('public projection, escaped state and eight concurrent request-isolated renders')
// Actual built Node renderer, no browser globals. Synthetic origins are strings only; no HTTP.
assert.equal(typeof window,'undefined')
const withCover=raw=>{const b=boot();b.products[0].coverImage=raw;return b}
const srcInDoc=html=>html.match(/<img\b[^>]*\bsrc="([^"]+)"/)?.[1]
const avatar='/static/images/demo-player-beichen', revision=createHash('sha256').update(await readFile(path.join(dist,avatar+'.webp'))).digest('hex').slice(0,16)
const versioned=avatar+'.webp?v='+revision, tenant='https://tenant.example', other='https://another-tenant.example'
const [own,foreign]=await Promise.all([tenant,other].map(o=>render(withCover(tenant+avatar+'.jpg'),o)))
assert.equal(srcInDoc(own),versioned);assert.equal(srcInDoc(foreign),tenant+avatar+'.jpg')
assert.equal(srcInDoc(await render(withCover(tenant+avatar+'.jpg?v=old'),tenant)),avatar+'.jpg?v=old')
assert.equal(srcInDoc(await render(withCover('/uploads/a.jpg'))),'/uploads/a.jpg')
const spoof=withCover(tenant+avatar+'.jpg');Object.assign(spoof,{host:tenant,publicOrigin:tenant});await assert.rejects(render(spoof))
for(const invalid of [tenant+'/',tenant+'/path','http://tenant.example','https://user@tenant.example'])
  await assert.rejects(render(withCover(avatar+'.jpg'),invalid))
await assert.rejects(render(withCover('http://127.0.0.1:8001'+avatar+'.jpg'),'http://127.0.0.1:8002'))
pass('real Node SSR: exact trusted origin, concurrent foreign origin, preserved query, no Host or bootstrap trust')
let siteAge='false',price=71,documentSSR=true,serverMaintenance=false,theme='default',sku=false
const requests=[]
const server=createServer(async(req,res)=>{
 try{
  assert.equal(req.method,'GET');const u=new URL(req.url,'http://127.0.0.1'),p=u.pathname
  requests.push({path:p,query:u.search});res.setHeader('Cache-Control','no-store')
  if(p.startsWith('/api/')){
   let data=[]
   if(p.endsWith('/config/site'))data={age_confirmation_enabled:siteAge,site_name:'本地商店'}
   if(p.endsWith('/public/bootstrap'))data=boot('本地首卡',price)
   if(p.endsWith('/config/theme'))data={id:theme}
   if(p.endsWith('/app/product/3'))data={product:{id:3,name:'详情独立读取',price:99,coverImage:photo},categoryName:'测试分类'}
   if(p.endsWith('/skus'))data={required:false,items:[]}
   res.setHeader('Content-Type','application/json');if(serverMaintenance&&p.endsWith('/public/bootstrap')){res.statusCode=503;return res.end(JSON.stringify({code:503,maintenance:true,data:null}))}
   return res.end(JSON.stringify({code:200,data}))
  }
  if(p.startsWith('/assets/')||p.startsWith('/static/')||['/ssr-home-admit.js','/entry-shell.js','/entry-skeleton.js','/favicon.ico'].includes(p)){
   const root=dist,f=path.resolve(root,'.'+p);if(!f.startsWith(root+path.sep))throw Error('path')
   const buf=await readFile(f).catch(()=>null);if(!buf){res.statusCode=404;return res.end()}
   res.setHeader('Content-Type',({'.js':'text/javascript','.css':'text/css','.jpg':'image/jpeg','.svg':'image/svg+xml','.webp':'image/webp','.woff2':'font/woff2'})[path.extname(f)]||'application/octet-stream');return res.end(buf)
  }
  res.setHeader('Content-Type','text/html; charset=utf-8')
  const b=boot('本地首卡',price);if(sku)b.products[0]={...b.products[0],skuRequired:true,skuStartingPrice:83}
  const ok=p==='/'&&!u.search&&documentSSR&&siteAge==='false'&&!serverMaintenance
  res.setHeader('X-Delta-Lab-Mode',ok?'ssr':'csr')
  return res.end(ok?await render(b,origin):template)
 }catch(e){res.statusCode=500;res.end(e.name)}
})
await new Promise(ok=>server.listen(0,'127.0.0.1',ok))
const origin='http://127.0.0.1:'+server.address().port
let browser;const latch=()=>{let release;return {promise:new Promise(ok=>release=ok),release}}
const card='#content a[data-product-presentation][href="/products/3"]'
async function rig({width=390,mode='normal',color='default'}={}){
 const ctx=await browser.newContext({viewport:{width,height:844},deviceScaleFactor:1,isMobile:true,serviceWorkers:'block'})
 const page=await ctx.newPage(),main=latch(),requested=latch(),warnings=[],denied=[]
 page.on('pageerror',e=>warnings.push(e.message));page.on('console',m=>{if(/hydration|mismatch/i.test(m.text()))warnings.push(m.text())})
 await page.addInitScript(({mode,color})=>{
   if(color!=='default')localStorage.setItem('delta-h5:paint:'+location.host,JSON.stringify({id:color,until:Date.now()+60000}))
   if(['user','player','cs','guest'].includes(mode))(mode==='guest'?sessionStorage:localStorage).setItem('delta-h5:session:'+location.host+':'+mode,'local-test')
   if(mode==='no-storage')Object.defineProperty(window,'localStorage',{get(){throw new Error('unavailable')}})
   window.__sawSSR=false
   new MutationObserver(()=>{if(document.querySelector('[data-ssr-showing] [data-product-presentation]'))window.__sawSSR=true}).observe(document,{subtree:true,childList:true,attributes:true})
 },{mode,color})
 await page.route('**/*',async route=>{const u=new URL(route.request().url());if(u.origin!==origin){denied.push(u.origin);return route.abort()}
  if(/^\/assets\/index-[^/]+\.js$/.test(u.pathname)){requested.release();await main.promise}
  return route.continue().catch(()=>{})
 })
 return {ctx,page,main,requested,warnings,denied,close:async()=>{main.release();await ctx.close()}}
}
const geometry=page=>page.evaluate(()=>Object.fromEntries(['.shell','.topbar','main','.fallback-banner','.home-search','.home-categories','[data-product-presentation]','.card-title','.price','.tabbar'].map(q=>{const b=document.querySelector(q).getBoundingClientRect();return [q,[b.x,b.y,b.width,b.height]]})))
async function before(r){await r.page.goto(origin+'/',{waitUntil:'commit'});await r.requested.promise;await expect(r.page.locator('#app')).toHaveAttribute('data-ssr-showing','');await expect(r.page.locator(card)).toBeVisible()}
async function visiblePhoto(page){await expect.poll(()=>page.locator(card+' img').evaluate(i=>i.complete&&i.naturalWidth>0&&Number(getComputedStyle(i).opacity)===1)).toBe(true)}
try{
 browser=await chromium.launch({executablePath:process.env.DELTA_CHROMIUM_PATH,args:['--disable-background-networking','--proxy-server=http://127.0.0.1:9','--proxy-bypass-list=127.0.0.1','--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1']})
 // Same absolute URL reaches built SSR and the unmodified CSR data path.
 photo=origin+avatar+'.jpg'
 for(const ssr of [true,false]){
   documentSSR=ssr;const r=await rig()
   try{
     if(ssr){await before(r);await visiblePhoto(r.page);await expect(r.page.locator(card+' img')).toHaveAttribute('src',versioned)
       await r.page.locator(card+' img').evaluate(img=>window.__avatarNode=img)
     }else await r.page.goto(origin,{waitUntil:'commit'})
     r.main.release();await expect(r.page.locator('#app')).not.toHaveAttribute('data-ssr-showing','')
     await visiblePhoto(r.page);await expect(r.page.locator(card+' img')).toHaveAttribute('src',versioned)
     if(ssr)assert(await r.page.locator(card+' img').evaluate(img=>img===window.__avatarNode))
     assert.deepEqual(r.warnings,[]);assert.deepEqual(r.denied,[])
     pass(ssr?'actual browser: same-origin absolute avatar before and after hydration, same img':'normal browser CSR: raw absolute avatar resolves to the identical versioned WebP')
   }finally{await r.close()}
 }
 documentSSR=true;photo='/static/images/home-hero-operator.jpg'
 // Use the real admission gate and withhold the client entry: measure the
 // category image before and after Vue adopts it, not two CSR navigations.
 for(const width of [320,390]){
  const r=await rig({width})
  try{
   const b=boot(),art='/static/local-wide-category.svg'
   b.categories=[{id:4,name:'无圆角',icon:art,iconSize:40,iconRadiusEnabled:false,iconRadius:14},
     {id:5,name:'自定义圆角',icon:art,iconSize:48,iconRadiusEnabled:true,iconRadius:8},
     {id:6,name:'默认圆角',icon:art,iconSize:56,iconRadiusEnabled:true,iconRadius:null}]
   await r.page.route(origin+'/',async route=>route.fulfill({contentType:'text/html; charset=utf-8',body:await render(b,origin)}))
   await r.page.route(origin+art,route=>route.fulfill({contentType:'image/svg+xml',body:'<svg xmlns="http://www.w3.org/2000/svg" width="180" height="60"><rect width="180" height="60" fill="#666"/></svg>'}))
   const images=r.page.locator('.home-categories .category-art img')
   const measure=()=>images.evaluateAll(nodes=>nodes.map(el=>{
    const box=el.getBoundingClientRect(),frame=el.parentElement
    return [box.x,box.y,box.width,box.height,getComputedStyle(frame).borderRadius,getComputedStyle(el).objectFit]
   }))
   await before(r);await expect(images).toHaveCount(3)
   await expect.poll(()=>images.evaluateAll(a=>a.every(i=>i.complete&&i.naturalWidth===180))).toBe(true)
   await r.page.evaluate(()=>document.fonts.ready)
   const pre=await measure()
   assert.deepEqual(pre.map(row=>row.slice(2)),[[40,40,'0px','cover'],[48,48,'8px','cover'],[56,56,'22%','cover']])
   await images.evaluateAll(a=>window.__categoryArt=a)
   r.main.release();await expect(r.page.locator('#app')).not.toHaveAttribute('data-ssr-showing','')
   assert.deepEqual(await measure(),pre)
   assert(await images.evaluateAll(a=>a.length===3&&a.every((i,n)=>i===window.__categoryArt[n])))
   assert.deepEqual(r.warnings,[]);assert.deepEqual(r.denied,[])
   pass('category clipping and image geometry unchanged across real hydration '+width+'px',{pre})
  }finally{await r.close()}
 }
 // The configured first slide must already match the client, before its entry loads.
 for(const effect of ['slide','fade','card']){
  const r=await rig({width:320})
  try{
   const b=boot()
   Object.assign(b.site,{banner_transition:effect,banner_aspect_ratio:'16/9',banner_image_fit:'contain',
     banner_autoplay:'false',banner_indicators_visible:'true',banner_loop:'false',banner_interval_ms:'8000'})
   b.banners=[1,2].map(id=>({id,imageUrl:photo,title:'活动 '+id,linkType:'product',linkValue:String(id)}))
   await r.page.route(origin+'/',async route=>route.fulfill({contentType:'text/html; charset=utf-8',body:await render(b,origin)}))
   const rail=r.page.getByRole('region',{name:'活动'})
   const slide=rail.getByRole('link',{name:'活动 1'})
   const dots=r.page.getByRole('group',{name:'活动轮播控制'})
   const check=async()=>{
    await expect(rail.locator('..')).toHaveAttribute('data-banner-transition',effect)
    await expect(slide.locator('img')).toHaveCSS('object-fit','contain')
    await expect(dots.getByRole('button',{name:'查看第 1 张活动'})).toHaveAttribute('aria-current','true')
    await expect(dots.getByRole('button',{name:'暂停轮播'})).toHaveCount(0)
    return rail.evaluate(el=>el.getBoundingClientRect().height)
   }
   await before(r)
   const height=await check()
   await slide.evaluate(el=>window.__bannerFirst=el)
   r.main.release()
   await expect(r.page.locator('#app')).not.toHaveAttribute('data-ssr-showing','')
   assert.equal(await check(),height)
   assert(await slide.evaluate(el=>el===window.__bannerFirst))
   await rail.press('End')
   await expect(dots.getByRole('button',{name:'查看第 2 张活动'})).toHaveAttribute('aria-current','true')
   assert.deepEqual(r.warnings,[]);assert.deepEqual(r.denied,[])
   pass('configured '+effect+' carousel preserves the first slide across hydration and adopts keyboard input',{height})
  }finally{await r.close()}
 }
 // Notices arrive after SSR. The constrained content column must already match the
 // adopted page; a clipped documentElement alone cannot detect an oversized grid track.
 {const r=await rig({width:360});try{
   const title='合成公告与项目说明'.repeat(8),wide='/static/home-geometry.svg',b=boot(title)
   b.banners=[1,2].map(id=>({id,imageUrl:wide,title}))
   b.products=[3,4].map(id=>({id,name:title,price:71,coverImage:wide}))
   await r.page.route(origin+'/',async route=>route.fulfill({contentType:'text/html; charset=utf-8',body:await render(b,origin)}))
   await r.page.route(origin+wide,route=>route.fulfill({contentType:'image/svg+xml',body:'<svg xmlns="http://www.w3.org/2000/svg" width="2400" height="960"/>'}))
   await r.page.route(origin+'/api/public/bootstrap',route=>route.fulfill({json:{code:200,data:b}}))
   await r.page.route(origin+'/api/system/notice/active',route=>route.fulfill({json:{code:200,data:[{id:1,title,popupDisplay:0}]}}))
   const measure=()=>r.page.evaluate(()=>{
     const screen=document.querySelector('.screen'),css=getComputedStyle(screen),rect=screen.getBoundingClientRect()
     const bounds=[rect.left+parseFloat(css.paddingLeft),rect.right-parseFloat(css.paddingRight)]
     const edges=q=>{const r=document.querySelector(q).getBoundingClientRect();return [r.left,r.right]}
     return {bounds,track:parseFloat(css.gridTemplateColumns),banner:edges('.banner-strip'),categories:edges('.home-categories'),
       rightCard:edges('[data-product-presentation][href="/products/4"]'),nav:edges('.tabbar')}
   })
   await before(r);await expect(r.page.locator('.notice-entry')).toHaveCount(0)
   const pre=await measure()
   assert.equal(pre.track,pre.bounds[1]-pre.bounds[0]);assert.deepEqual(pre.banner,pre.bounds)
   assert.deepEqual(pre.categories,pre.bounds);assert.equal(pre.rightCard[1],pre.bounds[1])
   assert(pre.bounds[0]>0 && pre.bounds[1]<360 && pre.nav[0]>=0 && pre.nav[1]<=360)
   r.main.release();await expect(r.page.locator('#app')).not.toHaveAttribute('data-ssr-showing','')
   const notice=r.page.locator('a.notice-entry');await expect(notice).toBeVisible()
   const post=await measure(),noticeEdges=await notice.evaluate(e=>{const b=e.getBoundingClientRect();return [b.left,b.right]})
   assert.deepEqual(post,pre);assert.deepEqual(noticeEdges,post.bounds)
   assert.deepEqual(r.warnings,[]);assert.deepEqual(r.denied,[])
   pass('360px SSR grid remains fitted when hydration adds a long notice',{viewport:360,pre,post,noticeEdges})
 }finally{await r.close()}}
 for(const [width,color] of [[390,'default'],[320,'dark'],[414,'neumorphism']]){
  theme=color;price=71;sku=width===414;const r=await rig({width,color})
  try{
   const since=requests.length;await before(r);await visiblePhoto(r.page);await r.page.evaluate(()=>document.fonts.ready)
   await expect(r.page.locator(card)).toContainText(sku?'¥83.00 起':'¥71.00')
   const pre=await geometry(r.page),b=pre[card]||pre['[data-product-presentation]'];assert(b[1]>=0&&b[1]+b[3]<=844)
   const hit=await r.page.locator(card).evaluate(el=>{const b=el.getBoundingClientRect();return el.contains(document.elementFromPoint(b.x+b.width/2,b.y+b.height/2))});assert(hit)
   await r.page.evaluate(()=>{window.__same=['.shell','.topbar','main','[data-product-presentation]','.card-title','.price','.tabbar'].map(q=>document.querySelector(q));window.__same.push(window.__same[4].firstChild);window.__docSentinel=true})
   await r.page.screenshot({path:path.join(output,color+'-before.png'),animations:'disabled',scale:'css'})
   r.main.release();await expect(r.page.locator('#app')).not.toHaveAttribute('data-ssr-showing','');await expect(r.page.locator('.shell')).toHaveAttribute('data-view','home')
   await visiblePhoto(r.page);const post=await geometry(r.page)
   const identities=await r.page.evaluate(()=>{const current=['.shell','.topbar','main','[data-product-presentation]','.card-title','.price','.tabbar'].map(q=>document.querySelector(q));current.push(current[4].firstChild);return current.map((el,i)=>el!=null&&el===window.__same[i])})
   assert(identities.every(Boolean),'node identity: '+JSON.stringify(identities));assert.deepEqual(post,pre);assert.equal(requests.slice(since).filter(x=>x.path==='/api/public/bootstrap').length,0)
   await r.page.screenshot({path:path.join(output,color+'-after.png'),animations:'disabled',scale:'css'})
   await r.page.locator(card).focus();await r.page.locator(card).press('Enter');await expect(r.page.locator('#content')).toContainText('详情独立读取');assert(await r.page.evaluate(()=>window.__docSentinel===true))
   price=72;await r.page.goBack();await expect(r.page.locator(card)).toContainText('¥72.00');assert.equal(requests.slice(since).filter(x=>x.path==='/api/public/bootstrap').length,1)
   assert.deepEqual(r.warnings,[]);assert.deepEqual(r.denied,[]);pass('same Vue subtree, visible actual image, hydrated keyboard detail/back: '+color,{width,pre,post,identities,hit,freshReturnPrice:72})
  }finally{await r.close()}
 }
 sku=false;theme='default'
 {const r=await rig();try{await before(r);await r.page.locator(card).click();await expect(r.page).toHaveURL(origin+'/products/3');assert(!await r.page.evaluate(()=>!!document.querySelector('[data-ssr-showing]')));r.main.release();await expect(r.page.locator('#content')).toContainText('详情独立读取');pass('native detail navigation with application bytes held, followed by real detail mount')}finally{await r.close()}}
 for(const [mode,url] of [['user','/'],['player','/'],['guest','/'],['cs','/'],['no-storage','/'],['normal','/#/pages/account/index'],['normal','/?code=lab'],['normal','/products/3']]){
  const r=await rig({mode});try{await r.page.goto(origin+url,{waitUntil:'commit'});await r.requested.promise;await r.page.locator('#app').waitFor({state:'attached'});await r.page.waitForFunction(()=>document.readyState!=='loading'||!document.querySelector('#delta-home-markup')&&document.querySelector('#boot-pending'));await expect(r.page.locator(card)).toHaveCount(0);assert(!await r.page.evaluate(()=>window.__sawSSR));pass('pre-admission veto '+mode+' '+url)}finally{await r.close()}
 }
 for(const what of ['storage','pagehide','hash','maintenance']){
  const r=await rig();try{await before(r);await r.page.evaluate(what=>{if(what==='hash')location.hash='lab-veto';else if(what==='storage')window.dispatchEvent(new StorageEvent('storage',{key:'delta-h5:session:'+location.host+':user'}));else window.dispatchEvent(new Event(what==='maintenance'?'delta:maintenance-required':'pagehide'))},what);await expect(r.page.locator(card)).toHaveCount(0);await expect(r.page.locator('#boot-pending')).toBeVisible();if(what==='maintenance'){r.main.release();await expect(r.page.locator('.shell')).toHaveAttribute('data-view','maintenance');await expect(r.page.locator(card)).toHaveCount(0)}pass('pending adoption revoked: '+what)}finally{await r.close()}
 }
 {const r=await rig();try{await before(r);r.main.release();await expect(r.page.locator('#app')).not.toHaveAttribute('data-ssr-showing','');siteAge='true';await r.page.evaluate(()=>document.dispatchEvent(new Event('visibilitychange')));await expect(r.page.getByRole('button',{name:'未满 18 岁'})).toBeVisible();await expect(r.page.locator(card)).toHaveCount(0);pass('foreground age recheck closes previously admitted storefront')}finally{siteAge='false';await r.close()}}

 {const r=await rig();try{
  let broken=true
  await r.page.route('**/assets/HomeView-*.js',rt=>broken?rt.abort():rt.continue())
  await before(r);r.main.release()
  await expect(r.page.getByRole('button',{name:'重新打开'})).toBeVisible();await expect(r.page.locator(card)).toHaveCount(0)
  broken=false;price=73
  await r.page.getByRole('button',{name:'重新打开'}).click();await expect(r.page.locator(card)).toContainText('¥73.00')
  await expect(r.page.locator('#app')).not.toHaveAttribute('data-ssr-showing','')
  pass('route chunk failure restores real retry; new HTTP document has fresh price')
 }finally{await r.close()}}
 {const r=await rig();try{
  await r.page.route('**/ssr-home-admit.js',rt=>rt.abort())
  await r.page.goto(origin+'/',{waitUntil:'commit'});await r.requested.promise;await expect(r.page.locator(card)).toHaveCount(0)
  r.main.release();await expect(r.page.locator(card)).toBeVisible();assert(!await r.page.evaluate(()=>window.__sawSSR))
  pass('blocked admission script stays closed, then normal gated CSR works')
 }finally{await r.close()}}
 {const r=await rig();try{
   siteAge='true';await r.page.goto(origin+'/',{waitUntil:'commit'});await r.requested.promise;await expect(r.page.locator(card)).toHaveCount(0)
   r.main.release();const reject=r.page.getByRole('button',{name:'未满 18 岁'});await expect(reject).toBeVisible();await reject.click();await expect(r.page.locator(card)).toHaveCount(0)
   pass('required age and underage path use original application')
 }finally{siteAge='false';await r.close()}}
 {const r=await rig();try{
   serverMaintenance=true;r.main.release();await r.page.goto(origin+'/');await expect(r.page.locator('.shell')).toHaveAttribute('data-view','maintenance');await expect(r.page.locator(card)).toHaveCount(0);pass('maintenance denial never installs SSR storefront')
 }finally{serverMaintenance=false;await r.close()}}
 for(const [width,color] of [[390,'default'],[320,'dark'],[414,'neumorphism']]){
  theme=color;price=71;sku=width===414;documentSSR=false
  const r=await rig({width,color});try{
   r.main.release();await r.page.goto(origin+'/');await expect(r.page.locator(card)).toBeVisible();await visiblePhoto(r.page);await r.page.evaluate(()=>document.fonts.ready)
   const normal=await geometry(r.page);assert.deepEqual(normal,done.find(x=>x.width===width&&x.pre).pre);pass('unmodified CSR route layout matches pre-hydration SSR: '+color,{normal})
  }finally{documentSSR=true;await r.close()}
 }
} catch(e){fail=String(e.stack||e);console.error(fail)}finally{await browser?.close();await new Promise(ok=>server.close(ok));await writeFile(path.join(output,'proof.json'),JSON.stringify({done,fail:fail||null,scope:'local production artifact & fresh GET fixtures, no timing'},null,2))}
if(fail)process.exitCode=1
