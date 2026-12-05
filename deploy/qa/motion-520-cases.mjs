// Scenarios operate the shipped components. No HTML/CSS injection, account import or real send.
import assert from 'node:assert/strict'
import { fixtureResponse } from './theme-route-fixtures.mjs'

const item = {id:4,name:'QA 服务',price:12,status:1,coverImage:'/static/images/delta-default-avatar.png'}
export function fixture(p, method, state, scenario) {
  const ok = data => ({code:200,data})
  if (method === 'POST') {
    const allowed = {favorite:'/user/favorites/4',follow:'/user/follows/4','user-plane':'/common/chat/message/send'}
    if (scenario === 'staff-plane' && p === '/common/chat/message/read') return ok(0)
    if (p !== allowed[scenario]) return
    state.writes++
    return ok({id:99,following:true,followerCount:1})
  }
  if (method !== 'GET') return
  if (scenario === 'staff-plane') {
    if (p === '/cs/chat/sessions') return ok({records:[{id:17,targetName:'QA 会话',type:'USER_CS',status:'OPEN'}]})
    if (p === '/common/chat/message/list') return ok({records:[]})
    const res=fixtureResponse({pathname:p,method,auth:'cs'})
    return res.known ? res.body : ok({})
  }
  if (p === '/user/favorites/4/status' || p === '/user/follows/4/status') {
    if (state.writes) state.readbacks++
    return ok({favorited:state.writes>0,following:state.writes>0})
  }
  const data={
    '/system/config/site':{age_confirmation_enabled:'false'},
    '/system/config/theme':{id:'default',userSwitchEnabled:'false'},
    '/order/11':{id:11,productName:'QA 服务',status:'CONFIRMED'},
    '/app/product/4':{product:item}, '/app/product/4/skus':{required:false,items:[]},
    '/app/players/4':{id:4,nickname:'QA 打手',followerCount:0},
    '/user/membership':{enabled:true,tier:{name:'QA 会员',minSpend:0,discountRate:.95},netSpend:75,nextTier:{name:'QA 进阶'},nextThreshold:100},
    '/system/recharge-packages':[50,100,300].map(n=>({id:'qa-'+n,name:'QA '+n,amount:String(n),bonus:'5'})),
    '/user/wallet':{balance:'0.00'}, '/common/chat/session/17':{id:17,targetType:'PLAYER',targetName:'QA 会话',status:'ACTIVE',unreadCount:0},
    '/common/chat/message/list':{records:[],pages:1},
  }
  return ok(data[p] ?? {})
}

async function waitUntil(fn){
  const until=Date.now()+5000
  while(!fn()){assert(Date.now()<until);await new Promise(r=>setTimeout(r,30))}
}
const entry = {home:'/',catalog:'/catalog?search=1',players:'/players',card:'/catalog',refresh:'/catalog',
  rating:'/reviews/new?orderId=11',poster:'/account/membership',neon:'/wallet/recharge',favorite:'/products/4',
  follow:'/players/4','user-plane':'/messages/17','staff-plane':'/h5/chat/service'}
export const scenarios=Object.keys(entry)
export const publicCases=new Set(scenarios.slice(0,5))

async function gesture(page, cancel, beforeRelease) {
  const cdp=await page.context().newCDPSession(page)
  try {
    // CDP generates trusted touch input, including a genuine touchcancel. No DOM dispatch.
    await page.evaluate(()=>scrollTo(0,0))
    const {x,y}=await page.locator('.catalog-results').evaluate(el=>{
      const r=el.getBoundingClientRect()
      for(let y=Math.max(8,Math.ceil(r.top+8));y<Math.min(innerHeight-155,r.bottom);y+=14){
        const x=Math.round(r.left+r.width*.55), hit=document.elementFromPoint(x,y)
        if(el.contains(hit)&&!hit.closest('input,select,textarea,button,[role=combobox],.banner-strip'))return {x,y}
      }
      throw Error('no pull surface')
    })
    const send=(type,dy)=>cdp.send('Input.dispatchTouchEvent',{type,touchPoints:dy==null?[]:[{x,y:y+dy}]})
    await send('touchStart',0)
    for(const dy of [12,30,65,100,135])await send('touchMove',dy)
    await page.getByText('松开刷新',{exact:true}).waitFor()
    await beforeRelease?.();await send(cancel?'touchCancel':'touchEnd')
  } finally {await cdp.detach()}
}

export async function runCase(name,{page,origin,reduce,state,shot,check,stage}) {
  const loc=s=>page.locator(s).first(), l=(s)=>page.locator(s)
  const wait=(fn,arg)=>page.waitForFunction(fn,arg,{timeout:5500})
  stage('open');await page.goto(origin+entry[name],{waitUntil:'domcontentloaded'})
  if(publicCases.has(name)) {
    // Do not accept terms or simulate a real person's age. Gate remains unverified if admission is required.
    if(await l('.entry-panel[open]').isVisible()) throw Error('age policy')
  }
  stage('component')
  const watchMotion=async selector=>{
    await page.evaluate(selector=>{
      window.__qaEffect=false
      const start=performance.now()
      function sample(){
        if(document.getAnimations().some(a=>a.effect?.target?.matches(selector) && a.effect.getTiming().duration>1))window.__qaEffect=true
        else if(performance.now()-start<10000)requestAnimationFrame(sample)
      }
      sample()
    },selector)
  }
  const verifyEffect=async()=>{
    if(reduce)await page.evaluate(()=>new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r))))
    else await wait(()=>window.__qaEffect)
    state.motionObserved=await page.evaluate(()=>window.__qaEffect)
    assert.equal(state.motionObserved,!reduce)
  }
  if (['home','catalog','players'].includes(name)) {
    await watchMotion('.goo-capsule,.goo-bead')
    if(name==='players') await page.getByRole('button',{name:'搜索打手'}).click()
    const input=loc('.goo-search-form input')
    // If autofocus fired before the observer, provoke a fresh blur/focus transition.
    if(name!=='home')await input.evaluate(el=>el.blur())
    await input.fill('QA')
    await wait(()=>document.querySelector('.goo-search-form')?.classList.contains('is-expanded'))
    assert.equal(await input.inputValue(),'QA');await verifyEffect()
    await shot(input) // crop: no customer suggestions, roster, purchase ticker or avatars
    const path=name==='players'?'/api/app/players':'/api/product/list'
    stage('search-read')
    const result=page.waitForResponse(r=>new URL(r.url()).pathname===path && new URL(r.url()).searchParams.get('keyword')==='QA' && r.ok())
    await Promise.all([result,input.press('Enter')]);await wait(()=>new URLSearchParams(location.search).get('q')==='QA')
  } else if(name==='refresh') {
    await loc('.catalog-results').waitFor()
    await wait(()=>!document.querySelector('.catalog-results [aria-busy=true]'))
    await page.waitForLoadState('networkidle')
    const reads=state.listReads
    assert(reads>0)
    stage('touchcancel');await gesture(page,true);await loc('.island-drip-host').waitFor({state:'detached'})
    assert.equal(state.listReads,reads)
    stage('pull-release')
    await gesture(page,false,()=>shot(loc('.drip-caption')));await loc('.island-drip-host').waitFor({state:'detached'})
    assert.equal(state.listReads,reads+1)
  } else if(name==='card') {
    const card=loc('a[data-product-presentation]:has([data-shared-end=card][data-media-state=ready])')
    await card.waitFor();await card.scrollIntoViewIfNeeded()
    const doc=await page.evaluateHandle(()=>document)
    // Observe the actual non-interactive overlay. Never read titles, image URLs or user identifiers.
    await page.evaluate(()=>{
      const stats=window.__motionQA={fwd:0,back:0}
      const ob=new MutationObserver(records=>{for(const r of records)for(const n of r.addedNodes)
        if(n.nodeType===1 && n.matches('.shared-media-flight')) stats[n.dataset.sharedDirection==='forward'?'fwd':'back']++})
      ob.observe(document.body,{childList:true})
    })
    stage('forward');await card.click()
    await loc('[data-shared-end=hero][data-media-state=ready]').waitFor()
    if(!reduce) await wait(()=>window.__motionQA.fwd>0)
    await loc('.shared-media-flight').waitFor({state:'detached'})
    const back=page.getByRole('button',{name:'返回',exact:true}).first()
    await page.waitForLoadState('networkidle')
    await shot(back) // fixed affordance on the real detail, not product media or reviews
    stage('return');await back.click()
    await card.waitFor()
    if(!reduce) await wait(()=>window.__motionQA.back>0)
    await loc('.shared-media-flight').waitFor({state:'detached'})
    assert(await doc.evaluate(d=>d===document))
    if(reduce)assert.deepEqual(await page.evaluate(()=>window.__motionQA),{fwd:0,back:0})
    state.flights=await page.evaluate(()=>window.__motionQA)
  } else if(name==='rating') {
    const stars=l('.spring-stars .star-btn'),select=loc('.spring-stars select')
    await watchMotion('.star-glyph');await stars.nth(3).click();await verifyEffect();assert.equal(await select.inputValue(),'4')
    assert.equal(await stars.nth(3).getAttribute('aria-checked'),'true')
    await select.selectOption('2');assert.equal(await stars.nth(1).getAttribute('aria-checked'),'true')
    await shot(loc('.spring-stars'))
  } else if(name==='poster') {
    const wall=loc('.poster-wall'),cta=loc('.poster-cta')
    await cta.waitFor();assert.equal(await l('.poster-card').count(),8)
    assert.equal(await cta.getAttribute('href'),'/wallet/recharge')
    assert.equal(await wall.isVisible(),!reduce)
    if(!reduce){const before=await wall.getAttribute('style');await wait(s=>document.querySelector('.poster-wall').getAttribute('style')!==s,before)}
    await shot(loc('.living-posters'))
  } else if(name==='neon') {
    const tabs=l('.neon-dots [role=tab]'),radios=l('.package-choice input[type=radio]')
    await tabs.nth(1).click();assert(await radios.nth(1).isChecked())
    await radios.nth(2).check()
    await wait(()=>document.querySelectorAll('.neon-dots [role=tab]')[2]?.getAttribute('aria-selected')==='true')
    assert.equal(await radios.evaluateAll(xs=>xs.filter(x=>x.checked).length),1)
    await shot(loc('.neon-carousel'))
  } else if(name==='favorite'||name==='follow') {
    const btn=loc('.heart-burst-btn')
    await btn.waitFor();assert.equal(await btn.getAttribute('aria-pressed'),'false')
    await watchMotion('.heart-icon-stage');await btn.click();await verifyEffect();await wait(()=>document.querySelector('.heart-burst-btn')?.getAttribute('aria-pressed')==='true')
    assert.equal(state.writes,1);assert(state.readbacks>0);await shot(btn)
    await page.reload();await wait(()=>document.querySelector('.heart-burst-btn')?.getAttribute('aria-pressed')==='true')
    assert.equal(state.writes,1);assert(state.readbacks>=2)
  } else if(name==='user-plane') {
    const input=page.getByRole('textbox',{name:'消息',exact:true}),btn=loc('.plane-send-btn')
    await input.fill('QA');await watchMotion('.flying-plane');await btn.click();await verifyEffect()
    await wait(()=>document.querySelector('.plane-send-btn') && !document.querySelector('.plane-send-btn').classList.contains('armed'))
    assert.equal(state.writes,1);await shot(btn)
  } else {
    const room=page.getByRole('button',{name:/QA 会话/})
    await room.click()
    const input=page.getByRole('textbox',{name:'回复内容'})
    await input.fill('QA')
    if(state.wsEnabled) {
      await waitUntil(()=>state.wsAuth===1)
      await watchMotion('body > span[aria-hidden=true]')
    }
    await page.getByRole('button',{name:'发送',exact:true}).first().click()
    const btn=page.getByRole('button',{name:'发送',exact:true}).first()
    await shot(btn)
    assert.equal(state.writes,0)
    // WS is intentionally closed under JSON-only authorization. Never count the negative path as flight.
    if(!state.wsEnabled){assert.equal(await input.inputValue(),'QA');stage('staff-ws-auth-required');throw Error('no WS transport authorized')}
    await verifyEffect();await waitUntil(()=>state.wsSend===1)
    assert.equal(await input.inputValue(),'');assert.equal(state.wsUnexpected,0)
  }
  await check()
}
