// Explicitly scoped public inspection; no login, no persistent browser, no non-read HTTP or sockets.
import { chromium } from '@playwright/test'
const origin='https://kk.idcgov.cn'
const browser=await chromium.launch({executablePath:process.env.DELTA_CHROMIUM_PATH})
try {
  const ctx=await browser.newContext({viewport:{width:390,height:844},isMobile:true,serviceWorkers:'block'})
  const blocked=[],responses=[],errors=[]
  await ctx.route('**/*',r=>{
    const req=r.request(),u=new URL(req.url())
    if(!['GET','HEAD'].includes(req.method()) || (u.origin!==origin && !['image','font'].includes(req.resourceType()))){
      blocked.push([req.method(),req.resourceType()]);return r.abort()
    }
    return r.continue()
  })
  await ctx.routeWebSocket('**/*',ws=>ws.close())
  const page=await ctx.newPage();page.on('pageerror',e=>errors.push(e.name))
  page.on('response',r=>{if(r.status()>=400)responses.push([new URL(r.url()).pathname.replace(/\d+/g,':id'),r.status()])})
  const status=(await page.goto(origin,{waitUntil:'domcontentloaded',timeout:25000}))?.status()
  const gate=page.getByRole('button',{name:'已满 18 岁',exact:true}), nav=page.getByTestId('tabbar')
  await gate.or(nav).first().waitFor({timeout:12000})
  const gateShown=await gate.isVisible()
  if(gateShown)await gate.click()
  const rows=[]
  for(const name of ['首页','分类','打手']){
    await nav.getByRole('link',{name,exact:true}).click()
    await page.waitForTimeout(450)
    rows.push(await page.evaluate(()=>({path:location.pathname,view:document.querySelector('.shell')?.getAttribute('data-view'),
      width:innerWidth,overflow:document.documentElement.scrollWidth>innerWidth,
      choiceTriggers:document.querySelectorAll('.choice-trigger').length,nativeSelects:document.querySelectorAll('#content select').length,
      errorAlerts:document.querySelectorAll('#content [role=alert]').length})))
  }
  console.log(JSON.stringify({base:'public 520 before local changes',status,gateShown,rows,errors,responses,blocked},null,2))
} finally {await browser.close()}
