// Behavioral companion to motion-polish-browser.mjs. All traffic uses its loopback synthetic session.
import assert from 'node:assert/strict'
import { session, origin, ok, expectShellTheme, assertResolvedComponents } from './admin-routes-browser-fixture.mjs'
import { dashboardRead } from './dashboard-entry-fixture.mjs'

const latch=()=>{let release;const promise=new Promise(r=>{release=r});return {promise,release}}
const themes={light:'default',dark:'dark',frost:'neumorphism'}
const twoFrames=p=>p.evaluate(()=>new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(()=>r(true)))))

async function states({page,row,shot,h5,reduced,gates}){
  const prefix=h5?'/h5':'', go=p=>page.goto(origin+prefix+p), role=(r,name)=>page.getByRole(r,{name})
  const shape=kind=>page.locator(h5?'.layout-page-frame .h5-page-skeleton[data-type="'+(kind==='stat'?'dashboard':kind)+'"]:visible':'.layout-page-frame .read-skeleton[data-shape="'+kind+'"]:visible')
  const local=async()=>assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1&&!document.querySelector('.app-loading')&&
    !Array.from(document.querySelectorAll('.el-loading-mask')).some(e=>{let r=e.getBoundingClientRect();return r.width>=innerWidth*.95&&r.height>=innerHeight*.95})),'blocking read overlay or horizontal overflow')
  await go('/statistics/income-daily');await shape('stat').waitFor()
  await expectShellTheme(page,h5,themes[row.theme]);await local()
  const shimmer=await shape('stat').locator(h5?'.h5-sk-card':'.read-skeleton__parts').first().evaluate((e,h)=>getComputedStyle(e,h?'::after':null).animationName,h5)
  assert.equal(shimmer==='none',reduced,'computed skeleton motion');await shot('report-skeleton')
  assert.equal(await page.locator('.summary-value').count(),0,'skeleton must not show zero income')
  gates[0].release();await page.locator('.el-table__empty-text').first().waitFor();await shot('empty')
  await role('button','查询').click();await page.getByRole('status').filter({hasText:'正在加载收益日报'}).waitFor()
  assert.ok(await page.locator('.summary-value').first().isVisible());gates[1].release()
  const error=page.getByRole('alert').filter({hasText:'收益日报加载失败'})
  await error.waitFor();await local();await shot('error');await error.getByRole('button',{name:'重试'}).click();gates[2].release()
  await page.getByRole('row').filter({hasText:'2026-11-30'}).waitFor();await shot('recovered')
  await go('/product/list');await shape('list').waitFor();await local();await shot('list-skeleton');gates[3].release()
  await page.getByRole('row').filter({hasText:'合成测试服务'}).first().waitFor()
  await page.getByRole('button',{name:'编辑',exact:true}).first().click();await shape('detail').waitFor()
  assert.equal(await page.getByPlaceholder('请输入商品名称').count(),0,'no writable default form while detail is loading')
  await local();await shot('detail-skeleton');gates[4].release();const field=page.getByPlaceholder('请输入商品名称')
  await field.waitFor();assert.match(await field.inputValue(),/合成/);await field.fill('合成 QA 草稿，不提交');await shot('detail-form')
  assert.equal(await field.inputValue(),'合成 QA 草稿，不提交');await page.goBack();await page.getByPlaceholder(h5?'搜索商品名称':'商品名称',{exact:true}).waitFor()
  assert.equal(new URL(page.url()).pathname,prefix+'/product/list')
  await go('/chat/routing');const group=page.getByRole('tab',{name:'客服组',exact:true});await group.click()
  const panel=role('tabpanel','客服组');await panel.getByRole('button',{name:'新建客服组'}).click()
  const dialog=page.getByRole('dialog');await dialog.waitFor();await shot('dialog-form');await page.keyboard.press('Escape');await dialog.waitFor({state:'hidden'})
  assert.equal(await group.getAttribute('aria-selected'),'true')
  if(!h5){assert.equal(await page.locator('.h5-shell,.h5-bottom-nav').count(),0);assert.equal(await page.locator('html').getAttribute('data-h5-theme'),null)}
}

// Record the paint timeline *before* a real user action. Never slow, pause or rewrite product animations.
async function motion({page,row,shot,reduced}){
  await page.goto(origin+'/h5/dashboard',{waitUntil:'networkidle'});await expectShellTheme(page,true,themes[row.theme])
  const nav=page.getByRole('navigation',{name:'H5 快捷导航'}),marker=nav.locator('.h5-tab-marker')
  assert.ok(await marker.isVisible(),'1.37.1 moving tab marker missing')
  const trace=async(label,action,to,direction)=>{
    await page.evaluate(()=>{
      window.__mpFrames=[];window.__mpTrace=true
      function tick(){if(!window.__mpTrace)return;const marker=document.querySelector('.h5-tab-marker')
        const frames=Array.from(document.querySelectorAll('.h5-route-stack > .h5-page-frame')).map(el=>{
          const t=new DOMMatrixReadOnly(getComputedStyle(el).transform)
          return {x:t.m41,y:t.m42,inert:el.inert,hidden:el.getAttribute('aria-hidden')==='true',w:el.getBoundingClientRect().width}})
        if(window.__mpFrames.length<260)window.__mpFrames.push({f:frames,m:marker?.getBoundingClientRect().left})
        requestAnimationFrame(tick)
      }tick()
    })
    try{await action();await page.waitForURL(origin+to)
      // A URL can commit one paint before Vue attaches its CSS transition. Sample through the full motion window.
      await page.evaluate(()=>new Promise(resolve=>setTimeout(resolve,550)))
      await page.waitForFunction(()=>document.querySelectorAll('.h5-route-stack > .h5-page-frame').length===1&&!document.querySelector('.h5-route-stack > [inert],.h5-route-stack > .viewport-enter-active'))
      await page.evaluate(()=>Promise.all(document.querySelector('.h5-tab-marker').getAnimations().map(a=>a.finished.catch(()=>{}))).then(()=>true));await twoFrames(page)
    }finally{await page.evaluate(()=>{window.__mpTrace=false})}
    const samples=await page.evaluate(()=>window.__mpFrames),pairs=samples.filter(s=>s.f.length===2),all=samples.flatMap(s=>s.f)
    assert.ok(samples.length&&all.length,'missing browser paint samples')
    assert.ok(samples.every(s=>s.f.length<=2&&s.f.filter(f=>!f.inert).length<=1)&&all.every(f=>!f.inert||f.hidden),'duplicate live route/focus owner')
    assert.ok(all.every(f=>Math.abs(f.y)<1&&Math.abs(f.x)<=f.w+1),'vertical travel or overshoot')
    if(reduced)assert.ok(all.every(f=>Math.abs(f.x)<1),'reduced route displacement')
    else assert.ok(pairs.some(s=>s.f.some(f=>!f.inert&&f.x*direction>1)&&s.f.some(f=>f.inert&&f.x*direction < -1)),'missing simultaneously moving entry/exit '+label+' (two-frame paints '+pairs.length+'; samples '+samples.length+')')
    const xs=samples.map(s=>s.m).filter(Number.isFinite)
    if(label==='tab-forward'||label==='tab-back'){
      assert.ok(Math.abs(xs.at(-1)-xs[0])>24,'marker did not change slots')
      assert.ok(xs.every(x=>x>=Math.min(xs[0],xs.at(-1))-1&&x<=Math.max(xs[0],xs.at(-1))+1),'marker overshoot')
      if(!reduced)assert.ok(xs.some(x=>Math.abs(x-xs[0])>1&&Math.abs(x-xs.at(-1))>1),'no intermediate marker position')
      else assert.ok(xs.every(x=>Math.abs(x-xs[0])<=1||Math.abs(x-xs.at(-1))<=1),'animated marker under reduce')
    }
    row.motion[label]={frames:samples.length,pairedFrames:pairs.length,settledTo:to}
  }
  row.motion={}
  const tab=n=>nav.getByRole('button',{name:new RegExp('^'+n+'(?:，|$)')})
  await trace('tab-forward',()=>tab('我的').click(),'/h5/profile',1)
  await trace('tab-back',()=>tab('工作台').click(),'/h5/dashboard',-1)
  await trace('push',()=>page.getByRole('link',{name:'全部功能',exact:true}).click(),'/h5/modules',1)
  await trace('pop',()=>page.goBack(),'/h5/dashboard',-1)
  await tab('待办').click();await tab('消息').click();await tab('我的').click();await page.waitForURL(origin+'/h5/profile')
  await page.waitForFunction(()=>document.querySelectorAll('.h5-route-stack > .h5-page-frame').length===1&&!document.querySelector('.h5-route-stack > [inert],.h5-route-stack > .viewport-enter-active'))
  assert.equal(await nav.locator('[aria-current=page]').count(),1)
  await page.getByRole('button',{name:/主题外观/}).click();const sheet=page.getByRole('dialog',{name:'主题外观'})
  await sheet.waitFor();await shot('theme-sheet');await page.keyboard.press('Escape');await sheet.waitFor({state:'hidden'})
  assert.equal(await page.locator('.h5-route-stack > [inert]').count(),0)
}
export async function exercise({browser,png,report}){
  const cases=[]
  for(const width of [360,390])for(const theme of Object.keys(themes)){
    cases.push({width,theme,h5:true,reduced:width===360,group:'states'})
    cases.push({width,theme,h5:true,reduced:width===360,group:'motion'})
  }
  for(const [width,theme] of [[1440,'light'],[1280,'dark'],[390,'frost']])cases.push({width,theme,h5:false,reduced:width===390,group:'states'})
  for(const c of cases){
    const id=(c.h5?'staff':'pc')+'-'+c.group+'-'+c.width+'-'+c.theme,row={id,...c,images:[]};let n=0
    const gates=Array.from({length:5},latch),override=async x=>{
      if(c.group==='states'&&x.method==='GET'){
        if(x.pathname==='/admin/statistics/income-daily'){const i=n++;await gates[i]?.promise
          return i===1?{status:503,body:{code:503,msg:'合成断网'}}:ok(i===0?{list:[]}:{summary:{orderCount:17},list:[{statDate:'2026-11-30',orderCount:17}]})}
        if(x.pathname==='/product/list')await gates[3].promise
        if(x.pathname==='/product/900001')await gates[4].promise
      }
      return dashboardRead(x)
    }
    const {page,ctx,issues}=await session(browser,{h5:c.h5,theme:themes[c.theme],reduced:c.reduced,override})
    try{
      await page.setViewportSize({width:c.width,height:c.h5?844:900})
      const args={...c,page,row,gates,shot:async name=>{const image=await png(page,id+'-'+name);row.images.push(image)}}
      if(c.group==='motion')await motion(args);else{await states(args);assert.equal(n,3,'expected exactly one retry')}
      await assertResolvedComponents(page);assert.deepEqual([...issues],[]);row.pass=true
    }catch(e){row.error=e.message.split('\n').slice(0,4).join(' ');row.issues=[...issues];row.pass=false;try{row.images.push(await png(page,id+'-failed'))}catch{};console.error('FAIL',id,row.error)}
    finally{for(const g of gates)g.release();await ctx.close();report.cases.push(row)}
  }
}
