// Run from delta-h5: node scripts/navigation-benchmark.mjs <base-outDir> [first-port] [candidate-outDir]
import assert from 'node:assert/strict'
import { chromium } from '@playwright/test'
import { preview } from 'vite'
import { resolve } from 'node:path'
import { readFile } from 'node:fs/promises'
import { createHash } from 'node:crypto'
import os from 'node:os'

const [base, portArg='18873', other]=process.argv.slice(2), port=Number(portArg)
assert(base,'Specify a production outDir')
const dirs=[base,other].filter(Boolean), trials=Number(process.env.DELTA_NAV_TRIALS || 9)
assert(Number.isInteger(trials) && trials>0 && trials<=100)
const active='#content > .screen:not([inert])', card=id=>active+' a[href="/products/'+id+'"]'
async function settled(page,name,selector){
  await page.waitForFunction(({name,selector})=>{
    const screens=document.querySelectorAll('#content > .screen'), s=screens[0]
    return screens.length===1 && !s.inert && document.querySelector('.shell')?.dataset.view===name &&
      s.contains(document.querySelector(selector)) && !s.getAnimations().some(a=>a.playState==='running'||a.pending) &&
      !/(?:enter|leave)-(?:active|from|to)/.test(s.className)
  },{name,selector},{timeout:6000})
}
async function toCard(page,action,url,id){
  return page.evaluate(async({action,url,selector})=>{
    const start=performance.now()
    if(action==='sort'){
      const s=document.querySelector('#content select[aria-label="排序"]')
      s.value='sales';s.dispatchEvent(new Event('change',{bubbles:true}))
    }else if(action==='back') history.back()
    else document.querySelector('.tabbar a[href^="/catalog"]').click()
    do{
      await new Promise(requestAnimationFrame)
      const matched=action==='sort' ? location.pathname==='/catalog' && new URLSearchParams(location.search).get('sort')==='sales' : location.pathname+location.search===url
      if(matched && document.querySelector('.shell')?.dataset.view==='catalog' &&
         document.querySelector(selector)?.getBoundingClientRect().height>0)return performance.now()-start
    }while(performance.now()-start<4000)
    throw Error('Expected active '+selector+' at '+url+'; actual='+location.pathname+location.search)
  },{action,url,selector:card(id)})
}
async function rapid(page){
  return page.evaluate(async()=>{
    const routes=['/catalog','/players','/','/players','/catalog']
    const nav=document.querySelector('.tabbar'),stack=document.querySelector('#content')
    const frame=()=>new Promise(resolve=>requestAnimationFrame(()=>resolve(performance.now())))
    const t0=await frame(), input=[],present=routes.map(()=>null),gaps=[]
    let last=t0,peakScreens=0,settledMs=null,sameNav=true
    for(let n=0;;n++){
      if(n%2===0 && n/2<routes.length){
        input.push(performance.now());nav.querySelector('a[href="'+routes[n/2]+'"]').click()
      }
      const now=await frame(),i=input.length-1,path=routes[i];gaps.push(now-last);last=now
      sameNav &&= nav===document.querySelector('.tabbar')&&nav.getBoundingClientRect().height>0
      const screens=[...stack.querySelectorAll(':scope > .screen')]
      peakScreens=Math.max(peakScreens,screens.length)
      if(location.pathname===path && document.querySelector('.shell').dataset.view===(path==='/'?'home':path.slice(1)) && screens.some(s=>!s.inert)){
        present[i]??=now-input[i]
        if(i===routes.length-1 && screens.length===1 && !screens[0].getAnimations().some(a=>a.playState==='running'||a.pending) &&
          !/(?:enter|leave)-(?:active|from|to)/.test(screens[0].className))settledMs??=now-input[i]
      }
      if(i===routes.length-1 && now-input[i]>=600 && settledMs!==null)break
      if(now-t0>4000)throw Error('Final route did not settle')
    }
    return {presentMs:present,settledMs,peakScreens,sameNav,elapsedMs:last-t0,frames:gaps.length,longGaps:gaps.filter(x=>x>50).length,maxGapMs:Math.max(...gaps)}
  })
}
async function sample(browser,origin){
  const page=await browser.newPage({viewport:{width:390,height:844},deviceScaleFactor:1,isMobile:true,hasTouch:true,reducedMotion:'no-preference'})
  page.setDefaultTimeout(6000)
  const events=[],errors=[]
  page.on('request',r=>{const u=new URL(r.url());events.push({path:u.pathname,method:r.method(),sort:u.searchParams.get('orderBy')})})
  page.on('pageerror',e=>errors.push(e.message))
  const gets=n=>events.slice(n).filter(x=>x.method==='GET'&&x.path==='/api/product/list').map(x=>x.sort)
  try{
    await page.route('**/*',async r=>{
      const u=new URL(r.request().url()),p=u.pathname
      if(u.origin!==origin)return r.abort()
      if(!p.startsWith('/api/'))return r.continue()
      assert.equal(r.request().method(),'GET','Unexpected business write')
      const sorted=u.searchParams.get('orderBy')==='sales'
      const data=p.endsWith('/config/site')?{age_confirmation_enabled:'false',player_directory_enabled:'true'}:
        p.endsWith('/config/theme')?{id:'default'}:
        p.endsWith('/product/list')||p.endsWith('/product/recommend')?{records:[{id:sorted?7:3,name:sorted?'销量结果':'普通结果',price:1}],pages:1}:
        p.endsWith('/app/players')?{records:[{id:4,nickname:'样例打手'}],pages:1}:
        p.endsWith('/app/players/layout')?{licensed:true,layout:'list'}:[]
      await r.fulfill({json:{code:200,data}})
    })
    const nav=page.getByTestId('tabbar'),player=active+' [data-shared-media="player:4"]'
    await page.goto(origin)
    for(const [path,name,selector] of [['/catalog','catalog',card(3)],['/players','players',player],['/','home',active+' h2']]){
      await nav.locator('a[href="'+path+'"]').click()
      await settled(page,name,selector)
      await page.waitForLoadState('networkidle')
    }
    const offset=events.length,burst=await rapid(page),slice=events.slice(offset)
    Object.assign(burst,{requests:slice.length,apiRequests:slice.filter(x=>x.path.startsWith('/api/')).length,listGets:gets(offset)})
    assert(burst.sameNav)
    const flows={}
    for(const kind of ['ordinary','filteredBack','filteredTab']){
      await page.goto(origin+'/catalog')
      await settled(page,'catalog',card(3))
      let filter
      const id=kind==='ordinary'?3:7
      if(id===7){
        const offset=events.length,screen=await page.locator(active).elementHandle()
        const ms=await toCard(page,'sort','/catalog?sort=sales',7)
        await settled(page,'catalog',card(7))
        filter={ms,listGets:gets(offset),sameScreen:await screen.evaluate(el=>el===document.querySelector('#content > .screen'))}
        await screen.dispose()
      }
      const from=await page.evaluate(()=>location.pathname+location.search)
      const original=await page.locator(card(id)).elementHandle(),away=events.length
      await nav.locator('a[href="/players"]').click()
      await settled(page,'players',player)
      assert.equal(await original.evaluate(el=>el.isConnected),false,'Old card must be detached before return begins')
      const leaveGets=gets(away),start=events.length
      const target=kind==='filteredBack'?from:await nav.locator('a[href^="/catalog"]').getAttribute('href')
      const u=new URL(target,origin)
      assert(u.pathname==='/catalog' && [...u.searchParams].every(([k,v])=>!v || (k==='sort'&&v==='sales')))
      const returned=target.includes('sales')?7:3
      const ms=await toCard(page,kind==='filteredBack'?'back':'tab',target,returned)
      await settled(page,'catalog',card(returned))
      await page.waitForLoadState('networkidle')
      flows[kind]={target,ms,leaveGets,returnGets:gets(start),sameCard:await page.locator(card(returned)).evaluate((el,other)=>el===other,original),...(filter?{filter}:{})}
      await original.dispose()
    }
    assert.deepEqual(errors,[])
    return {burst,...flows}
  }finally{await page.close()}
}
const median=xs=>{assert(xs.length);const a=[...xs].sort((a,b)=>a-b);return (a[(a.length-1)>>1]+a[a.length>>1])/2}
const sum=xs=>xs.reduce((a,b)=>a+b,0)
function summary(rows){
  const b=rows.map(r=>r.burst),present=b.flatMap(x=>x.presentMs.filter(v=>v!==null))
  const out={rapid:{presented:present.length,inputs:b.length*5,firstScreenMs:median(present),finalSettledMs:median(b.map(x=>x.settledMs)),peakScreens:Math.max(...b.map(x=>x.peakScreens)),
    totalRequests:sum(b.map(x=>x.requests)),apiRequests:sum(b.map(x=>x.apiRequests)),listGets:sum(b.map(x=>x.listGets.length)),
    gapsOver50ms:sum(b.map(x=>x.longGaps)),maxGapMs:Math.max(...b.map(x=>x.maxGapMs))}}
  for(const key of ['ordinary','filteredBack','filteredTab']){
    const f=rows.map(r=>r[key])
    out[key]={cardMs:median(f.map(x=>x.ms)),listGets:sum(f.map(x=>x.returnGets.length)),leaveListGets:sum(f.map(x=>x.leaveGets.length)),
      nodeReuses:f.filter(x=>x.sameCard).length,targets:[...new Set(f.map(x=>x.target))],
      ...(key==='ordinary'?{}:{inPlaceMs:median(f.map(x=>x.filter.ms)),inPlaceListGets:sum(f.map(x=>x.filter.listGets.length)),inPlaceSameScreen:f.filter(x=>x.filter.sameScreen).length})}
  }
  return out
}
const bundles=[],servers=[]
let browser
try{
  for(const [i,dir] of dirs.entries()){
    const p=port+i,outDir=resolve(dir)
    assert(Number.isInteger(p)&&p>=1024&&p<=65535&&p!==18741,'Use independent ports')
    const indexSha256=createHash('sha256').update(await readFile(resolve(outDir,'index.html'))).digest('hex')
    servers.push(await preview({configFile:false,logLevel:'error',build:{outDir},preview:{host:'127.0.0.1',port:p,strictPort:true}}))
    bundles.push({outDir,indexSha256,port:p,samples:[]})
  }
  browser=await chromium.launch({executablePath:process.env.DELTA_CHROMIUM_PATH})
  for(let n=0;n<trials;n++)for(const b of n%2?[...bundles].reverse():bundles){
    console.error('Trial '+(n+1)+'/'+trials+' on '+b.port)
    b.samples.push(await sample(browser,'http://127.0.0.1:'+b.port))
  }
  for(const b of bundles)b.summary=summary(b.samples)
  console.log(JSON.stringify({version:2,trials,platform:{os:os.type()+' '+os.release(),cpu:os.cpus()[0]?.model,arch:os.arch(),
    node:process.version,browser:browser.version(),viewport:'390x844 DPR1 headless Chromium touch emulation; no throttle'},
    method:'Alternating A/B then B/A, one fresh context per trial. Warm routes; five synthetic clicks two rAFs apart, observe through 600ms after last input. First shell is not completed paint/data. Missed intermediate frames retained as null. Fresh documents for ordinary tab, sorted history Back and sorted tab return. Require settled players, disconnected old card before return; measure to first rAF with exact URL and expected live result. Sorted tab targets may differ. API data mocked; not device FPS or server latency.',bundles},null,2))
}finally{await browser?.close();for(const s of servers)await s.close()}
