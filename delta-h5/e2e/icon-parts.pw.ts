import { expect, type Locator, type Page } from '@playwright/test'
import { fixtureApi, test } from './apiFixture'

async function directory(page:Page) {
  const player={id:37,nickname:'测试选手',isOnline:1}
  await fixtureApi(page,r=>{
    const path=new URL(r.request().url()).pathname
    const data=path.endsWith('/config/site')?{player_directory_enabled:'true'}:
      path.endsWith('/app/players')?{records:[player],pages:1}:
      path.endsWith('/app/players/37')?player:[]
    return r.fulfill({json:{code:200,data}})
  })
}

for (const [width,reduced] of [[320,false],[390,false],[320,true],[390,true]] as const)
  test(`部件点击、键盘重放、导航激活 ${width}px · ${reduced?"减少动态":"标准动态"}`,async({page})=>{
    await page.setViewportSize({width,height:800})
    await page.emulateMedia({reducedMotion:reduced?'reduce':'no-preference'})
    await directory(page);await page.goto('/players')
    // Observe computed CSS animations inside the real buttons at the time of
    // dispatch; sampling after a locator assertion can miss a short animation.
    await page.evaluate(()=>{
      const seen:string[]=[]
      document.addEventListener('animationstart',e=>{
        if (e.target instanceof Element && e.target.hasAttribute('data-part'))
          seen.push(e.target.closest('[data-icon]')?.getAttribute('data-icon')+':'+e.animationName)
      })
      Object.assign(window,{seenIconAnimations:seen})
    })
    const traces=()=>page.evaluate(()=>(window as Window & {seenIconAnimations:string[]}).seenIconAnimations)
    const search=page.getByRole('button',{name:'搜索打手',exact:true})
    await expect(search.locator('svg use')).toHaveCount(0)
    await expect(search.locator('svg > [data-part]')).toHaveCount(2)
    await search.focus();await search.press('Enter')
    await expect(search).toHaveAttribute('aria-expanded','true')
    if (!reduced) await expect.poll(traces).toContain('header-search:icon-draw')

    const nav=page.getByTestId('tabbar'),catalog=nav.getByRole('link',{name:'分类',exact:true})
    await catalog.click()
    await expect(catalog.locator('svg')).toHaveAttribute('data-icon','tab-catalog-active')
    await expect(page).toHaveURL(/\/catalog$/)
    if (!reduced) await expect.poll(async()=>(await traces()).filter(s=>s==='tab-catalog-active:icon-draw').length).toBe(4)
    const length=await page.evaluate(()=>history.length)
    await catalog.press('Enter')
    if (!reduced) {
      // After settling, a same-tab click must start a fresh sequence.
      await expect(catalog.locator('svg')).not.toHaveAttribute('data-playing','')
      const count=(await traces()).length
      await catalog.click()
      await expect.poll(async()=>(await traces()).length).toBeGreaterThan(count)
      const timing=await catalog.evaluate(async owner=>{
        const svg=owner.querySelector('svg')!
        // Two clicks in the same task: cancel the old run, keep the replacement.
        owner.click();owner.click()
        const runs=Array.from(svg.children,el=>el.getAnimations()[0])
        const times=runs.map(a=>a.effect!.getTiming())
        // Freeze the browser animations rather than sleeping against a busy CI clock.
        for (const a of runs){a.pause();a.currentTime=350}
        const offsets=Array.from(svg.children,el=>parseFloat(getComputedStyle(el).strokeDashoffset))
        const length=Math.max(...times.map(t=>t.delay+Number(t.duration)))
        const keys=Array.from(svg.children,el=>el.getAttribute('pathLength'))
        await new Promise<void>(res=>requestAnimationFrame(()=>requestAnimationFrame(()=>res())))
        const playing=svg.hasAttribute('data-playing')
        for (const a of runs)a.play()
        await Promise.all(runs.map(a=>a.finished))
        return {delays:times.map(t=>t.delay),keys,offsets,length,playing}
      })
      expect(timing.keys).toEqual(['100','100','100','100'])
      expect(timing.delays).toEqual([0,70,140,210])
      expect(timing.length).toBeGreaterThanOrEqual(520)
      expect(timing.length).toBeLessThanOrEqual(680)
      expect(timing.playing).toBe(true)
      expect(timing.offsets.every(v=>v>0 && v<101)).toBe(true)
      expect(timing.offsets[0]).toBeLessThan(timing.offsets[3])
      await expect(catalog.locator('svg')).not.toHaveAttribute('data-playing','')
    } else {
      expect(await traces()).toEqual([])
      await expect(nav.locator('[data-playing]')).toHaveCount(0)
    }
    expect(await page.evaluate(()=>history.length)).toBe(length)
  })

test('打手详情顶部返回：冷开使用目录，同站历史保留原筛选',async({page})=>{
  await directory(page);await page.goto('/players/37')
  const back=page.getByRole('button',{name:'返回',exact:true})
  const length=await page.evaluate(()=>history.length)
  await back.click()
  await expect(page).toHaveURL(/\/players$/)
  expect(await page.evaluate(()=>history.length)).toBe(length)

  await page.goto('/players?sort=rating')
  await page.locator('a.player-link[href="/players/37"]').click()
  await expect(page).toHaveURL(/\/players\/37$/)
  await back.click()
  await expect(page).toHaveURL(/\/players\?sort=rating$/)
})

// Read the CSS effects during the same click dispatch, before a link unmounts
// its owner. Do not prevent navigation or reinstall the motion controller.
async function onClickParts(svg:Locator){
  return svg.evaluate(el=>{
    let parts:{name:string;delay:number;end:number;turn?:string}[]=[]
    const owner=el.closest<HTMLElement>('button,a')!
    owner.addEventListener('click',()=>{
      parts=[...el.children].map(part=>{
        const a=part.getAnimations()[0] as CSSAnimation
        const t=a.effect!.getTiming()
        const frames=(a.effect as KeyframeEffect).getKeyframes()
        return {name:a.animationName, delay:t.delay, end:t.delay+Number(t.duration),
          turn:String(frames[frames.length-1].transform??'')}
      })
    },{capture:true,once:true})
    owner.click()
    return parts
  })
}

test('齿轮、心形、星形、勾选与铃铛在真实入口使用各自的部件编排',async({page})=>{
  await directory(page)
  for (const [glyph,names,delays] of [
    ['header-settings',['icon-draw','icon-turn'],[75,0]],
    ['menu-heart',['icon-draw'],[0]],
    ['menu-review',['icon-starlight'],[0]],
    ['order-done',['icon-draw','icon-draw'],[0,90]],
    ['order-after',['icon-draw','icon-draw'],[0,90]],
    ['header-bell',['icon-swing','icon-swing'],[0,95]],
  ] as const){
    await page.goto(glyph==='header-bell'?'/':'/account')
    const svg=page.locator('svg[data-icon="'+glyph+'"]').first()
    await expect(svg).toBeVisible()
    const parts=await onClickParts(svg)
    expect(parts.map(x=>x.name),glyph).toEqual(names)
    expect(parts.map(x=>x.delay),glyph).toEqual(delays)
    expect(Math.max(...parts.map(x=>x.end)),glyph).toBeGreaterThanOrEqual(520)
    expect(Math.max(...parts.map(x=>x.end)),glyph).toBeLessThanOrEqual(680)
    if(glyph==='header-settings')expect(parts[1].turn).toBe('rotate(90deg)')
  }
})

test('六个导航字形切入后的线条次序与打手刷新整圈',async({page})=>{
  await page.addInitScript(()=>{localStorage.setItem('delta-h5:session:'+location.host+':player','local-player-fixture')})
  await fixtureApi(page,r=>{
    const p=new URL(r.request().url()).pathname
    const data=p.endsWith('/public/bootstrap')?{site:{player_directory_enabled:'true'},categories:[],banners:[],products:[]}:
      p.endsWith('/config/site')?{player_directory_enabled:'true'}:
      p.endsWith('/player/profile')?{id:5,status:'ACTIVE'}:
      /\/(work\/my|order\/hall|app\/players)$/.test(p)?{records:[],pages:1}:[]
    return r.fulfill({json:{code:200,data}})
  })
  for(const [route,glyph,delays] of [
    ['/','home',[0,130]],['/catalog','catalog',[0,70,140,210]],['/players','players',[0,90,140]],
    ['/messages','messages',[0,120,190]],['/account','account',[0,120]],
    ['/work/player/orders','orders',[0,120,190,260]],
  ] as const){
    await page.goto(route)
    const svg=page.getByTestId('tabbar').locator('[data-icon="tab-'+glyph+'-active"]')
    await expect(svg).toBeVisible()
    const parts=await onClickParts(svg)
    expect(parts.map(p=>p.delay),glyph).toEqual(delays)
    expect(parts.map(p=>p.name),glyph).toEqual(delays.map((_,i)=>glyph==='players'&&i===2?'icon-starlight':'icon-draw'))
    expect(Math.max(...parts.map(p=>p.end)),glyph).toBeLessThanOrEqual(680)
  }
  await page.goto('/work/player/hall')
  const refresh=page.locator('[data-icon="ui-refresh"]')
  await expect(refresh).toBeVisible()
  expect(await onClickParts(refresh)).toMatchObject([{name:'icon-turn',turn:'rotate(360deg)'}])
})
