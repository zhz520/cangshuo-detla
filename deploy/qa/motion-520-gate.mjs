// From repository root, Node 26 + installed delta-h5 Playwright and Chromium.
// QA_H5_ORIGIN / QA_ADMIN_ORIGIN = bare HTTPS origins (HTTP only on loopback).
// QA_H5_BUILD_ID / QA_ADMIN_BUILD_ID = exact 64-hex identities from trusted release evidence.
// QA_OUTPUT = NEW D: evidence directory. QA_TEMP optional. Never enable Playwright tracing/debug.
// Run: node deploy/qa/motion-520-gate.mjs ; exit 0 only for a complete, passing 72-cell matrix.
import assert from 'node:assert/strict'
import {mkdir,writeFile,rename,realpath,rm,mkdtemp} from 'node:fs/promises'
import {createHash} from 'node:crypto'
import path from 'node:path'
import {createRequire} from 'node:module'
import {fixture,publicCases,runCase,scenarios} from './motion-520-cases.mjs'
import {fixtureToken} from './theme-route-fixtures.mjs'

const env=process.env, require=createRequire(new URL('../../delta-h5/package.json',import.meta.url))
const widths=[320,390,1366],preferences=['no-preference','reduce']
const component=n=>n==='staff-plane'?'admin':'h5'
const publicReads=new Set(['/system/config/theme','/system/config/site','/public/bootstrap','/product/category/tree','/product/list',
  '/product/recommend','/product/recommend/categories','/system/notice/active','/app/display/purchase-feed',
  '/app/players','/app/players/categories','/app/players/layout','/product/flash-sale/active','/product/flash-sale/home'])
const publicRead=p=>publicReads.has(p)||/^\/(?:app\/product\/[1-9]\d*(?:\/skus)?|order\/review\/product\/[1-9]\d*)$/.test(p)
const staticPath=p=>/^\/assets\/[\w.-]+\.(?:m?js|css|svg|woff2?|png|webp|jpe?g)$/.test(p)||
  /^\/(?:entry-shell\.js|entry-skeleton\.js|ssr-home-admit\.js|favicon\.ico|[\w-]+-recovery\.js)$/.test(p)||
  /^\/static\/(?:images|category-icons|site-fonts)\/[\w./-]+\.(?:png|webp|jpe?g|svg|woff2?)$/.test(p)||p==='/static/membership-icons.svg'
const documents=/^\/(?:|catalog|players(?:\/[1-9]\d*)?|products\/[1-9]\d*|reviews\/new|wallet\/recharge|account\/membership|messages\/17|h5\/chat\/service)$/
function target(value) {
  const u=new URL(value)
  assert((u.protocol==='https:'||u.protocol==='http:'&&['localhost','127.0.0.1','[::1]'].includes(u.hostname))&&
    !u.username&&!u.password&&u.pathname==='/'&&!u.search&&!u.hash)
  return u.origin
}
function dpath(p){assert(typeof p==='string'&&/^D:[\\/]/i.test(p)&&/^D:[\\/]/i.test(path.resolve(p)));return path.resolve(p)}
async function identity(origin,component,expected){
  const r=await fetch(origin+'/cangshuo-version.json',{redirect:'error',cache:'no-store',signal:AbortSignal.timeout(7000)})
  assert(r.ok&&r.headers.get('content-type')?.includes('application/json'))
  const j=await r.json();assert(j.component===component&&j.buildId===expected)
  return j.buildId
}
const hex=b=>createHash('sha256').update(b).digest('hex')
async function main(){
  assert(!env.DEBUG&&!env.PWDEBUG&&!env.NODE_DEBUG&&!env.SSLKEYLOGFILE&&!env.PLAYWRIGHT_HTML_OPEN)
  const out=dpath(env.QA_OUTPUT), tempParent=dpath(env.QA_TEMP||'D:/CodexData/temp/motion-520-runs')
  await mkdir(path.dirname(out),{recursive:true});dpath(await realpath(path.dirname(out)))
  await mkdir(out);await mkdir(path.join(out,'shots'))
  await mkdir(tempParent,{recursive:true});dpath(await realpath(tempParent))
  const temp=await mkdtemp(path.join(tempParent,'run-'))
  for(const key of ['TEMP','TMP','TMPDIR'])env[key]=temp
  const rows=[], report={schema:'motion-520/v1',passed:false,expected:72,startedAt:new Date().toISOString(),rows}
  const save=async()=>{await writeFile(path.join(out,'motion-gate.tmp'),JSON.stringify(report,null,2)+'\n');await rename(path.join(out,'motion-gate.tmp'),path.join(out,'motion-gate.json'))}
  let browser
  try {
    await save()
    const origins={h5:target(env.QA_H5_ORIGIN),admin:target(env.QA_ADMIN_ORIGIN)}
    const ids={h5:env.QA_H5_BUILD_ID,admin:env.QA_ADMIN_BUILD_ID}
    for(const c of ['h5','admin']){assert(/^[a-f0-9]{64}$/.test(ids[c]));await identity(origins[c],c,ids[c])}
    report.buildIds=ids
    browser=await require('playwright').chromium.launch({executablePath:env.PLAYWRIGHT_CHROMIUM_EXECUTABLE,headless:true,
      args:['--disable-background-networking','--disable-quic','--disable-extensions','--force-webrtc-ip-handling-policy=disable_non_proxied_udp']})
    report.chromium=browser.version()
    for(const width of widths)for(const motion of preferences)for(const scenario of scenarios){
      const c=component(scenario),origin=origins[c],pub=publicCases.has(scenario)
      const row={scenario,width,motion,component:c,classification:pub?'anonymous-direct':'synthetic-api',buildId:null,
        stage:'identity',pageerrors:0,overflowPx:null,blocked:0,forbiddenWrites:0,apiErrors:0,fixtureWrites:0,readbacks:0,screenshot:null,passed:false}
      rows.push(row)
      let ctx
      try{
        row.buildId=await identity(origin,c,ids[c])
        const state={writes:0,readbacks:0,listReads:0,wsEnabled:scenario==='staff-plane'&&env.QA_STAFF_LOCAL_WS==='1',wsAuth:0,wsSend:0,wsUnexpected:0}
        ctx=await browser.newContext({viewport:{width,height:width===1366?900:844},hasTouch:true,deviceScaleFactor:1,
          reducedMotion:motion,serviceWorkers:'block',acceptDownloads:false})
        const page=await ctx.newPage()
        page.setDefaultTimeout(6000);page.setDefaultNavigationTimeout(15000)
        const cdp=await ctx.newCDPSession(page)
        // Stop redirects at the response boundary (Playwright's request routing alone skips redirect hops).
        await cdp.send('Fetch.enable',{patterns:[{requestStage:'Response'}]})
        cdp.on('Fetch.requestPaused',async e=>{
          const denied=e.responseStatusCode>=300&&e.responseStatusCode<400&&e.responseStatusCode!==304
          if(denied)row.blocked++
          await cdp.send(denied?'Fetch.failRequest':'Fetch.continueRequest',
            denied?{requestId:e.requestId,errorReason:'BlockedByClient'}:{requestId:e.requestId}).catch(()=>{})
        })
        page.on('pageerror',()=>row.pageerrors++)
        await ctx.routeWebSocket('**/*',ws=>{
          // Never connect to ANY upstream socket, even when explicitly opted in.
          if(!state.wsEnabled || ws.url()!==origin.replace(/^http/,'ws')+'/ws/chat')return ws.close()
          ws.onMessage(raw=>{
            try{
              const m=JSON.parse(raw)
              if(!state.wsAuth && m.type==='auth' && m.chatRole==='CS' && m.token===fixtureToken('cs')){
                state.wsAuth++;ws.send(JSON.stringify({type:'auth',success:true}));return
              }
              if(state.wsAuth===1 && !state.wsSend && m.action==='send' && m.type==='TEXT' && m.chatRole==='CS' &&
                 m.senderType==='CS' && String(m.sessionId)==='17' && m.content==='QA'){state.wsSend++;return}
            }catch{/* No raw frames or exception strings in evidence. */}
            state.wsUnexpected++;ws.close()
          })
        })
        if(state.wsEnabled)row.classification='synthetic-api+local-ws'
        if(!pub)await ctx.addInitScript(({origin,c,token})=>{
          if(location.origin!==origin)return
          if(c==='admin'){
            localStorage.setItem('delta_admin_token',token)
            localStorage.setItem('delta_admin_user',JSON.stringify({role:'cs',adminId:900001,nickname:'QA'}))
          }else localStorage.setItem('delta-h5:session:'+location.host+':user',token)
        },{origin,c,token:fixtureToken(c==='admin'?'cs':'user')})
        page.on('response',r=>{
          if(!pub)return
          const p=new URL(r.url()).pathname
          if(p==='/api/product/list'&&r.ok())state.listReads++
        })
        await ctx.route('**/*',async route=>{
          const req=route.request(),u=new URL(req.url()),p=u.pathname,method=req.method()
          const deny=()=>{row.blocked++;return route.abort('blockedbyclient').catch(()=>{})}
          try {
            if(u.origin!==origin||req.frame()!==page.mainFrame()||u.username||u.password)return deny()
            if(!pub&&p.startsWith('/api/')){
              const json=fixture(p.slice(4),method,state,scenario)
              if(json)return await route.fulfill({json})
            }
            if(method!=='GET'){row.forbiddenWrites++;return deny()}
            const headers=await req.allHeaders()
            if(headers.authorization||headers.cookie)return deny()
            if(req.isNavigationRequest()&&documents.test(p)&&(!u.search||['?orderId=11','?search=1'].includes(u.search)))return await route.continue()
            if(!u.search&&staticPath(p))return await route.continue()
            if(pub && p.startsWith('/api/') && publicRead(p.slice(4)))return await route.continue()
            // Only the published product image actually selected by the catalog/hero, never arbitrary /file reads.
            if(pub&&scenario==='card'&&req.resourceType()==='image'&&!u.search&&/^\/file\/\d{4}\/\d{2}\/\d{2}\/[\w-]+\.(png|webp|jpe?g)$/i.test(p)&&
              await page.evaluate(url=>[...document.querySelectorAll('[data-shared-media] img')].some(img=>img.src===url),u.href))return await route.continue()
            return deny()
          }catch{return deny()}
        })
        const failures=[]
        if(pub)page.on('response',r=>{
          if(new URL(r.url()).pathname.startsWith('/api/'))failures.push(r.json().then(j=>{if(!r.ok()||j.code!==200)row.apiErrors++},()=>{row.apiErrors++}))
        })
        const check=async()=>{
          const overflow=await page.evaluate(()=>Math.max(0,document.documentElement.scrollWidth-innerWidth))
          row.overflowPx=Math.max(row.overflowPx??0,overflow);assert(overflow<=1)
        }
        const shot=async locator=>{
          await check()
          // Only component crops. No full-page image, DOM dump, trace, headers, private URL or chat log.
          const name='shots/'+scenario+'-'+width+'-'+motion+'.png'
          const bytes=await locator.screenshot({timeout:5500,animations:'allow'})
          await writeFile(path.join(out,name),bytes)
          row.screenshot=name;row.pngSha256=hex(bytes)
        }
        try{
          assert.equal(await page.evaluate(()=>matchMedia('(prefers-reduced-motion: reduce)').matches),motion==='reduce')
          await runCase(scenario,{page,origin,state,reduce:motion==='reduce',shot,check,stage:s=>{row.stage=s}})
          await Promise.all(failures)
          assert(row.screenshot&&!row.pageerrors&&!row.forbiddenWrites&&!row.apiErrors)
          await identity(origin,c,ids[c]);row.stage='complete';row.passed=true
        }finally{
          row.wsAuth=state.wsAuth;row.wsSend=state.wsSend;row.wsUnexpected=state.wsUnexpected
          row.motionObserved=state.motionObserved??null
          if(state.flights)row.flights=state.flights
          row.fixtureWrites=state.writes;row.readbacks=state.readbacks
          if(row.overflowPx===null)await check().catch(()=>{})
        }
      }catch{ /* Whitelist-only evidence: Playwright errors can contain DOM, URLs and user content. */ }
      finally{await ctx?.close();await save()}
      console.log(scenario,width,motion,row.passed?'PASS':'FAIL:'+row.stage)
    }
    report.passed=rows.length===report.expected&&rows.every(r=>r.passed)
  }finally{
    await browser?.close();report.finishedAt=new Date().toISOString();await save()
    if(path.dirname(await realpath(temp))===await realpath(tempParent))await rm(temp,{recursive:true,force:true})
  }
  if(!report.passed)process.exitCode=1
}
main().catch(()=>{console.error('Gate stopped: check prerequisites, fresh D: output and pinned build identities.');process.exitCode=1})
