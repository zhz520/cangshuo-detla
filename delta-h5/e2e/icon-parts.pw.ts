import { expect, type Page } from '@playwright/test'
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

for (const [width,reduced] of [[390,false],[320,true]] as const)
  test(`部件点击、键盘重放、导航激活与减少动态 ${width}px`,async({page})=>{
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
    if (!reduced) await expect.poll(traces).toContain('header-search:icon-tap')

    const nav=page.getByTestId('tabbar'),catalog=nav.getByRole('link',{name:'分类',exact:true})
    await catalog.click()
    await expect(catalog.locator('svg')).toHaveAttribute('data-icon','tab-catalog-active')
    await expect(page).toHaveURL(/\/catalog$/)
    if (!reduced) await expect.poll(async()=>(await traces()).filter(s=>s==='tab-catalog-active:icon-hop').length).toBe(4)
    const length=await page.evaluate(()=>history.length)
    await catalog.press('Enter')
    if (!reduced) {
      // After settling, a same-tab click must start a fresh sequence.
      await expect(catalog.locator('svg')).not.toHaveAttribute('data-playing','')
      const count=(await traces()).length
      await catalog.click()
      await expect.poll(async()=>(await traces()).length).toBeGreaterThan(count)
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
