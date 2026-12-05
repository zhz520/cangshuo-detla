// node test/motion-polish-browser.mjs LOCAL_DIST NEW_OUTPUT [all|matrix|states]
import assert from 'node:assert/strict'
import path from 'node:path'
import { createHash } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import { mkdir, readFile, readdir, writeFile } from 'node:fs/promises'
import { fileURLToPath,pathToFileURL } from 'node:url'
import { buildInventory,repoRoot } from '../../deploy/qa/theme-route-inventory.mjs'
import { legacyConfigTabs } from '../src/utils/config-redirects.js'
import { origin,serveDist,session,expectShellTheme,assertResolvedComponents } from './admin-routes-browser-fixture.mjs'
import { dashboardRead } from './dashboard-entry-fixture.mjs'

const [input,destination,mode='all']=process.argv.slice(2)
assert.ok(input&&destination&&['all','states','matrix'].includes(mode),'pass local dist, NEW output, and mode')
assert.ok(!input.includes('://')&&path.isAbsolute(destination))
const dist=path.resolve(input),out=path.resolve(destination)
if(process.platform==='win32')assert.match(out,/^D:\\/i)
assert.ok(out!==dist&&!out.startsWith(dist+path.sep))
const sha=b=>createHash('sha256').update(b).digest('hex')
async function treeDigest(dir){
  const h=createHash('sha256')
  async function visit(root){for(const f of (await readdir(root,{withFileTypes:true})).sort((a,b)=>a.name<b.name?-1:1)){
    const p=path.join(root,f.name)
    if(f.isDirectory())await visit(p)
    else{assert.ok(f.isFile());h.update(path.relative(dir,p).split(path.sep).join('/')+'\0'+sha(await readFile(p))+'\n')}
  }}
  await visit(dir);return h.digest('hex')
}
await readFile(path.join(dist,'index.html'))
await mkdir(path.dirname(out),{recursive:true});await mkdir(out) // refuse to overwrite an earlier run
const sourceHash=async name=>sha(await readFile(new URL(name,import.meta.url)))
const mod=process.env.QA_PLAYWRIGHT_MODULE||'playwright'
const {chromium}=await import(path.isAbsolute(mod)?pathToFileURL(mod).href:mod)
const report={started:new Date().toISOString(),command:process.argv.slice(1),mode,dist,distDigest:await treeDigest(dist),
  runnerSHA256:sha(await readFile(fileURLToPath(import.meta.url))),stateRunnerSHA256:await sourceHash('./motion-polish-states.mjs'),head:execFileSync('git',['rev-parse','HEAD'],{cwd:repoRoot,encoding:'utf8'}).trim(),cases:[]}
try{report.distIdentity=JSON.parse(await readFile(path.join(dist,'cangshuo-version.json'),'utf8'))}catch(e){if(e.code!=='ENOENT')throw e}
const workers=Number(process.env.MOTION_POLISH_WORKERS||3);assert.ok(Number.isInteger(workers)&&workers>=1&&workers<=6)
const themes={light:'default',dark:'dark',frost:'neumorphism'}
const png=async(page,id)=>{const file=id+'.png',b=await page.screenshot({path:path.join(out,file),timeout:15000});return {file,sha256:sha(b)}}
const stop=await serveDist(dist),browser=await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE||undefined})
report.chromium=browser.version()
function geometry(){
  const d=document.documentElement,m=document.querySelector('main'),nav=document.querySelector('.h5-bottom-nav'),clip=[]
  if(m)for(const el of m.querySelectorAll('button,input:not([type=hidden]),select,textarea,h1,h2,h3')){
    const r=el.getBoundingClientRect();if(!r.width||!r.height||r.bottom<0||r.top>innerHeight||getComputedStyle(el).visibility==='hidden')continue
    if(r.left>=-1&&r.right<=d.clientWidth+1)continue
    let port=false
    for(let p=el.parentElement;p&&p!==m;p=p.parentElement)if(/auto|scroll/.test(getComputedStyle(p).overflowX)&&p.scrollWidth>p.clientWidth){port=true;break}
    if(!port)clip.push({tag:el.tagName,class:String(el.className).slice(0,80),left:Math.round(r.left),right:Math.round(r.right)})
  }
  return {liveFrames:document.querySelectorAll('.h5-page-frame:not([inert])').length,navFixed:!!nav&&getComputedStyle(nav).position==='fixed',
    rootTheme:d.dataset.h5Theme,decorativeIconLinks:nav?Array.from(nav.querySelectorAll('button')).every(b=>b.getAttribute('aria-label')&&b.querySelector('svg[aria-hidden="true"]')):null,
    width:d.clientWidth,rootScroll:d.scrollWidth,mainWidth:m?.clientWidth,mainScroll:m?.scrollWidth,clipped:clip.slice(0,8),
    nav:nav?[...nav.querySelectorAll('button')].map(b=>{const r=b.getBoundingClientRect();return {label:b.querySelector('.h5-tab-label')?.textContent,w:r.width,h:r.height,left:r.left,right:r.right,bottom:r.bottom}}):[],
    runningIcons:document.getAnimations().filter(a=>a.playState==='running'&&a.effect?.target?.closest?.('.h5-icon')&&a.effect.getTiming().iterations===Infinity).length}
}
async function matrix(){
  const inv=await buildInventory(),leaves=inv.routes.admin.filter(r=>r.variant==='h5')
  const canonical=leaves.map(r=>{const tab=legacyConfigTabs[r.path.slice(3)];return {from:r.samplePath,to:tab?'/h5/system/config':r.samplePath,title:tab?'系统配置':r.title,auth:r.fixtureAuth,kind:r.purpose,query:tab?{tab}:{}}})
  const aliases=inv.redirects.filter(r=>r.variant==='h5').map(r=>{const u=new URL(r.target,origin),dest=canonical.find(c=>c.from===u.pathname);assert.ok(dest,'missing redirect target '+r.target);return {...dest,from:r.path,kind:'redirect',query:{...dest.query,...Object.fromEntries(u.searchParams)}}})
  const routes=[...canonical,...aliases];assert.equal(new Set(routes.map(r=>r.from)).size,routes.length)
  const jobs=[390,360].flatMap(width=>Object.entries(themes).flatMap(([theme,fixtureTheme])=>routes.map(r=>({...r,width,theme,fixtureTheme}))))
  report.inventory={leaves:leaves.length,redirects:aliases.length,matrixExpected:jobs.length}
  let next=0
  async function worker(){while(next<jobs.length){
    const c=jobs[next++],id=c.width+'-'+c.theme+'-'+c.from.substring(1).replaceAll('/','--'),row={id,route:c.from,destination:c.to,kind:c.kind,width:c.width,theme:c.theme}
    const {page,ctx,issues}=await session(browser,{h5:true,theme:c.fixtureTheme,auth:c.auth,override:dashboardRead})
    try{
      await page.setViewportSize({width:c.width,height:844});await page.goto(origin+c.from,{waitUntil:'networkidle'})
      await page.waitForFunction(({to,title})=>location.pathname===to&&document.title.split(' - ')[0]===title,c,{timeout:30000})
      await expectShellTheme(page,true,c.fixtureTheme)
      for(const [k,v] of Object.entries(c.query))assert.equal(new URL(page.url()).searchParams.get(k),v)
      if(c.auth==='anonymous')await page.getByPlaceholder('用户名').waitFor()
      else{
        const frame=page.locator('main .h5-page-frame');await frame.locator(':scope > *').first().waitFor();assert.ok((await frame.innerText()).trim(),'empty route')
        if(c.kind.startsWith('intentional-'))await frame.getByRole('heading',{name:c.kind.slice(-3),exact:true}).waitFor()
        else assert.equal(await frame.locator('.error-page').count(),0,'unexpected error page')
      }
      await page.evaluate(()=>document.fonts.ready.then(()=>true));row.image=await png(page,id);const g=row.layout=await page.evaluate(geometry)
      assert.equal(g.width,c.width);assert.ok(g.rootScroll<=c.width+1,'root overflow '+g.rootScroll)
      if(c.auth!=='anonymous'){
        assert.equal(g.liveFrames,1,'one live route frame');assert.ok(g.navFixed,'bottom navigation not anchored');assert.equal(g.rootTheme,c.theme)
        assert.ok(g.decorativeIconLinks,'nav buttons must have names and decorative glyphs')
        assert.ok(g.mainScroll<=g.mainWidth+1,'main overflow '+g.mainScroll)
        assert.deepEqual(g.nav.map(x=>x.label),['工作台','订单','待办','消息','我的'])
        assert.ok(g.nav.every(b=>b.w>=44&&b.h>=44&&b.left>=-1&&b.right<=c.width+1&&b.bottom<=845),'nav target bounds')
      }
      assert.equal(g.runningIcons,0,'perpetual decorative icon')
      assert.equal(g.clipped.length,0,'offscreen controls without scrollport: '+JSON.stringify(g.clipped[0]))
      assert.equal(await page.locator('.app-route-error:visible,.load-feedback--error:visible,.site-config-error:visible').count(),0,'visible load error')
      await assertResolvedComponents(page);assert.deepEqual([...issues],[]);row.pass=true
    }catch(e){row.pass=false;row.error=e.message.split('\n').slice(0,3).join(' ');row.issues=[...issues];if(!row.image)try{row.image=await png(page,id)}catch{};console.error('FAIL',id,row.error)}
    finally{report.cases.push(row);await ctx.close()}
  }}
  await Promise.all(Array.from({length:workers},worker));assert.equal(report.cases.length,jobs.length)
}
try{
  if(mode!=='states')await matrix()
  if(mode!=='matrix'){const {exercise}=await import('./motion-polish-states.mjs');await exercise({browser,png,report})}
}catch(e){report.fatal=e.stack;console.error(e)}
finally{
  await browser.close();await stop();report.finished=new Date().toISOString();report.cases.sort((a,b)=>a.id.localeCompare(b.id))
  report.passed=report.cases.filter(c=>c.pass).length;report.failed=report.cases.length-report.passed
  if(report.distDigest!==await treeDigest(dist))report.fatal='dist changed during run'
  await writeFile(path.join(out,'report.json'),JSON.stringify(report,null,2)+'\n')
  console.log(JSON.stringify({out,total:report.cases.length,passed:report.passed,failed:report.failed,fatal:!!report.fatal}))
  if(report.failed||report.fatal)process.exitCode=1
}
