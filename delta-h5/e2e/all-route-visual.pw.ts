import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect, type Page } from '@playwright/test'
import { mkdir,writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import { test, fixtureApi } from './apiFixture'
import { routes } from './route-visual/samples'

// From a real rendered entry use its actual header back or sibling tab. A
// terminal guard has its own UI, but leaving it must not reload the document,
// draw two pages, leave a fixed action behind, or use a vertical transition.
async function inspectExit(page:Page, name:string) {
  const main=page.getByRole('main'), root=await main.elementHandle()
  const top=['home','catalog','players','messages','account'].includes(name)
  if(top){
    const target=name==='catalog'?'首页':'分类'
    await page.getByTestId('tabbar').getByRole('link',{name:target,exact:true}).click()
  }else if(['conversation','conversation-by-order','player-conversation','player-conversation-by-order'].includes(name)){
    const to=name.startsWith('player-')?'player-messages':'messages'
    const back=page.getByRole('link',{name:'返回消息',exact:true})
    await expect(back).toHaveCount(1)
    await back.click()
    await expect(page.locator('.shell')).toHaveAttribute('data-view',to)
  }else await page.getByRole('button',{name:'返回',exact:true}).click()
  await expect(page.locator('.shell')).not.toHaveAttribute('data-view',name)
  const screen=main.locator(':scope > .screen')
  await expect(screen).toHaveCount(1)
  await expect(screen).toHaveAttribute('data-motion',top?/^(previous|next)$/:/^back$/)
  await expect(screen).toHaveCSS('animation-name',top?'navigation-tab-in':'navigation-detail-in')
  const duration=await screen.evaluate(el=>parseFloat(getComputedStyle(el).animationDuration))
  expect(duration).toBeGreaterThan(0)
  await expect.poll(()=>screen.evaluate(el=>el.getAnimations().filter(a=>a.playState==='running').length)).toBe(0)
  expect(await root!.evaluate(el=>el.isConnected&&el===document.getElementById('content'))).toBe(true)
  expect(await screen.evaluate(el=>getComputedStyle(el).transform)).toBe('none')
  expect(await screen.evaluate(el=>document.documentElement.scrollWidth<=innerWidth+1)).toBe(true)
  await root!.dispose()
}
// Cold load every production route through Vite's real entry. Protected routes are
// intentionally observed as anonymous; the role-based behavior is covered in the feature suites.
for (const width of [320,375,390,414,440,1024]) for(let i=0;i<routes.length;i+=8){
  const group=routes.slice(i,i+8)
  test('冷启动 '+width+'px：'+group.map(r=>r.name).join('、'), async({page})=>{
    test.setTimeout(90000)
    await page.setViewportSize({width,height:844})
    const unexpected:string[]=[]
    page.on('pageerror',e=>unexpected.push(e.name+': '+e.message.slice(0,160)))
    page.on('response',r=>{if(r.status()>=400)unexpected.push('HTTP '+r.status()+' '+new URL(r.url()).pathname)})
    await fixtureApi(page,async r=>{
      const p=new URL(r.request().url()).pathname
      if(r.request().method()!=='GET'){unexpected.push('write '+p);return r.abort()}
      const site={player_directory_enabled:'false',order_purchase_enabled:'true'}
      const data=p==='/api/public/bootstrap'?homeBootstrap({site}):p.endsWith('/config/site')?site:
        p.startsWith('/api/app/display/')?{items:[]}:
        p==='/api/app/users/17/home'?{id:'17',nickname:'矩阵公开用户'}:
        p.endsWith('/app/product/17')?{product:{id:17,name:'矩阵双人服务',price:36},categoryName:'测试分类'}:
        p.endsWith('/product/list')?{records:[],pages:1}:[]
      return r.fulfill({json:{code:200,data}})
    })
    const dir=process.env.DELTA_VISUAL_DIR && join(process.env.DELTA_VISUAL_DIR,'routes-guest',String(width))
    if(dir)await mkdir(dir,{recursive:true})
    for(const {name,url,marker} of group)await test.step(name,async()=>{
      await page.goto(url)
      await expect(page.locator('.shell')).toHaveAttribute('data-view',name)
      const main=page.locator('#content')
      await expect.soft(main.getByText(marker,{exact:false}).first(),name+' body: '+marker).toBeVisible({timeout:1600})
      const widths=await main.evaluate(el=>({doc:document.documentElement.scrollWidth,main:el.scrollWidth,client:innerWidth}))
      expect.soft(widths.doc,name+' document overflow').toBeLessThanOrEqual(widths.client+1)
      expect.soft(widths.main,name+' content overflow').toBeLessThanOrEqual(widths.client+1)
      if(name==='product'){
        const bar=main.getByRole('region',{name:'购买操作'})
        await expect(bar).toBeInViewport()
        expect.soft(await bar.evaluate(el=>Math.abs(innerHeight-el.getBoundingClientRect().bottom)),'Sparse detail keeps its purchase action at the bottom').toBeLessThanOrEqual(2)
      }
      if(dir){
        // A lab observation, not device FPS or authenticated business latency.
        const timing=await page.evaluate(()=>({readyCheckpointMs:Math.round(performance.now()),
          fcpMs:performance.getEntriesByName('first-contentful-paint')[0]?.startTime??null,
          navigation:performance.getEntriesByType('navigation').length,resources:performance.getEntriesByType('resource').length}))
        await writeFile(join(dir,name+'.json'),JSON.stringify({name,width,scope:'isolated anonymous entry',...timing}))
        await page.screenshot({path:join(dir,name+'.png'),animations:'disabled',scale:'css'})
      }
      if(width===390)await inspectExit(page,name)
    })
    expect(unexpected).toEqual([])
  })
}
