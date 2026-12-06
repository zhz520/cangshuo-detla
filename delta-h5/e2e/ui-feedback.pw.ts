import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect } from '@playwright/test'
import { test, fixtureApi } from './apiFixture'

test('慢网与失败：分类结果就地显示一个骨架，重试后消失且保留导航', async ({page})=>{
  let release!:()=>void, reads=0
  const hold=new Promise<void>(r=>{release=r})
  await fixtureApi(page,async route=>{
    const path=new URL(route.request().url()).pathname
    if(path.endsWith('/product/list')){
      if(++reads===1){await hold;return route.fulfill({status:503,json:{code:503,message:'商品读取失败'}})}
      return route.fulfill({json:{code:200,data:{records:[],pages:1}}})
    }
    return route.fulfill({json:{code:200,data:[]}})
  })
  await page.goto('/catalog')
  const list=page.getByRole('region',{name:'商品列表'}),nav=page.getByRole('navigation',{name:'主导航'})
  await expect(list.locator('[aria-busy=true]')).toHaveCount(1)
  await expect(nav).toBeVisible();release()
  await expect(list.getByRole('alert')).toBeVisible()
  await expect(list.locator('[aria-busy=true]')).toHaveCount(0)
  await list.getByRole('button',{name:'重试'}).click()
  await expect(list.getByText('暂无内容',{exact:true})).toBeVisible()
  await expect(list.getByRole('alert')).toHaveCount(0)
  expect(reads).toBe(2)
})
for(const theme of ['default','dark','neumorphism']){
  test('主题、键盘焦点和减少动态效果：'+theme,async({page})=>{
    await page.emulateMedia({reducedMotion:'reduce'})
    await fixtureApi(page, r=>r.fulfill({json:{code:200,data:[]}}))
    await page.route('**/api/system/config/theme',r=>r.fulfill({json:{code:200,data:{id:theme,userSwitchEnabled:'false'}}}))
    await page.goto('/catalog')
    await expect(page.locator('html')).toHaveAttribute('data-theme',theme)
    const nav=page.getByRole('navigation',{name:'主导航'})
    await expect(nav).toBeVisible()
    await page.keyboard.press('Tab')
    const focus=page.locator(':focus')
    await expect(focus).toBeVisible()
    expect(await focus.evaluate(el=>getComputedStyle(el).outlineStyle)).not.toBe('none')
    const ratios=await nav.evaluate(el=>{
      function light(css:string){
        const rgb=(css.match(/[0-9.]+/g)??[]).slice(0,3).map(n=>Number(n)/255).map(n=>n<=.04045?n/12.92:((n+.055)/1.055)**2.4)
        return .2126*rgb[0]+.7152*rgb[1]+.0722*rgb[2]
      }
      const barBg=light(getComputedStyle(el).backgroundColor)
      const marker=el.querySelector('.tab-marker i')
      const pillBg=marker?light(getComputedStyle(marker).backgroundColor):barBg
      return [...el.querySelectorAll('a')].map(a=>{
        const fg=light(getComputedStyle(a).color)
        const bg=a.classList.contains('router-link-exact-active')?pillBg:barBg
        return (Math.max(fg,bg)+.05)/(Math.min(fg,bg)+.05)
      })
    })
    expect(Math.min(...ratios)).toBeGreaterThanOrEqual(4.5)
    expect(await nav.locator('a').first().evaluate(el=>getComputedStyle(el).transitionDuration)).toBe('0s')
    await expect(nav).toBeInViewport()
  })
}


test('首次路由资源失败给出恢复入口，未点击不重复请求或写业务',async({page})=>{
  await fixtureApi(page, r=>r.fulfill({json:{code:200,data:[]}}))
  let requests=0,writes=0,documents=0,offline=true
  page.on('request',req=>{if(req.isNavigationRequest() && req.frame()===page.mainFrame())documents++;if(new URL(req.url()).pathname.startsWith('/api/') && req.method()!=='GET')writes++})
  await page.route(u=>/\/assets\/CatalogView-[^/]+\.js$|\/features\/catalog\/CatalogView\.vue$/.test(u.pathname),async r=>{
    requests++;if(offline)return r.abort('failed')
    return r.continue()
  })
  await page.goto('/catalog')
  await expect(page.getByRole('heading',{name:'页面未能打开'})).toBeVisible()
  const retry=page.getByRole('button',{name:'重新打开'})
  await expect(retry).toBeFocused()
  expect(writes).toBe(0);expect(requests).toBeGreaterThan(0);expect(documents).toBe(1)
  offline=false
  await retry.click()
  await expect(page.getByRole('region',{name:'商品列表'})).toBeVisible()
  await expect(page.getByRole('heading',{name:'页面未能打开'})).toHaveCount(0)
  expect(writes).toBe(0)
})

const noticeModule=(u:URL)=>/\/assets\/richText-[^/]+\.js$|\/shared\/richText\.ts$/.test(u.pathname)

for(const mode of ['none','acknowledged','fails','leave'] as const){
  test('首页公告资源与首屏隔离：'+mode, async({page})=>{
    let reads=0,broken=mode==='fails',writes=0
    let resume!:()=>void
    const wait=new Promise<void>(resolve=>{resume=resolve})
    if(mode==='acknowledged')await page.addInitScript(()=>localStorage.setItem('delta-h5:notice-seen:'+location.host,JSON.stringify(['42:r1'])))
    await page.route(noticeModule,async r=>{
      reads++
      if(broken)return r.abort()
      if(mode==='leave')await wait
      return r.continue()
    })
    await fixtureApi(page,r=>{
      const path=new URL(r.request().url()).pathname
      if(r.request().method()!=='GET'){writes++;return r.abort()}
      const site={site_name:'测试商城',notice_popup_every_visit:'false'}
      const data=path==='/api/public/bootstrap'?homeBootstrap({site,products:[{id:3,name:'冷启动商品',price:2}]}):
        path.endsWith('/config/site')?site:
        path.endsWith('/notice/active')?(mode==='none'?[]:[{id:42,title:'业务公告',updatedAt:'r1',popupDisplay:1,content:'<p><strong style="position:fixed">公告正文</strong></p>'}]):
        []
      return r.fulfill({json:{code:200,data}})
    })
    try{
      await page.goto('/')
      const card=page.locator('a[href="/products/3"]').filter({hasText:'冷启动商品'})
      await expect(card).toBeVisible()
      const modal=page.getByRole('dialog',{name:'业务公告'})
      if(mode==='none'||mode==='acknowledged'){
        await card.click({trial:true});await page.waitForLoadState('networkidle')
        expect(reads).toBe(0);await expect(modal).toHaveCount(0)
      }else{
        await expect.poll(()=>reads).toBeGreaterThan(0)
        await expect(modal).toHaveCount(0)
        if(mode==='fails'){
          const error=page.getByRole('alert').filter({hasText:'公告正文'})
          await expect(error).toBeVisible();await card.click({trial:true})
          expect(await page.evaluate(()=>localStorage.getItem('delta-h5:notice-seen:'+location.host))).toBeNull()
          broken=false;await error.getByRole('button',{name:'重试'}).click()
        }else{
          await page.getByTestId('tabbar').getByRole('link',{name:'分类',exact:true}).click()
          await expect(page).toHaveURL(/\/catalog$/);resume()
          await expect(modal).toHaveCount(0)
          await page.getByTestId('tabbar').getByRole('link',{name:'首页',exact:true}).click()
        }
        const bodyStrong=modal.locator('.notice-body strong')
        await expect(bodyStrong).toHaveText('公告正文')
        await expect(bodyStrong).not.toHaveAttribute('style',/./)
        await modal.getByRole('button',{name:'关闭'}).click()
        await expect.poll(()=>page.evaluate(()=>localStorage.getItem('delta-h5:notice-seen:'+location.host))).toContain('42:r1')
      }
      expect(writes).toBe(0)
    }finally{resume()}
  })
}
