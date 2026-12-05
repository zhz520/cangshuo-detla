import {expect,type Page,type TestInfo} from '@playwright/test'
import {fileURLToPath} from 'node:url'
import {test,fixtureApi} from './apiFixture'

const cover='/static/images/home-hero-operator.jpg', second='/file/training-gallery.webp'
async function product(page:Page) {
  let reads=0
  await page.route('**'+second,r=>r.fulfill({path:fileURLToPath(new URL('../public/static/images/wallet-landscape.webp',import.meta.url))}))
  await fixtureApi(page,async r=>{
    const path=new URL(r.request().url()).pathname
    expect(r.request().method()).toBe('GET')
    const routes:Record<string,unknown>={
      '/api/system/config/site':{order_purchase_enabled:'true'},'/api/product/flash-sale/active':{active:false},
      '/api/order/review/product/51':{records:[],pages:1},'/api/app/product/51':{
        id:51,name:'训练预约',price:20,coverImage:cover,images:JSON.stringify([second]),detail:'<p>本地训练时段与预约说明。</p>'.repeat(48)},
    }
    expect(routes,path).toHaveProperty(path)
    if(path==='/api/app/product/51')reads++
    return r.fulfill({json:{code:200,data:routes[path]}})
  })
  return ()=>reads
}
async function shot(page:Page,info:TestInfo,name:string) {
  const path=info.outputPath(name+'.png')
  await page.screenshot({path,animations:'disabled',scale:'css'})
  await info.attach(name,{path,contentType:'image/png'})
}
for(const width of [320,390]) test.describe('共享反馈 '+width,()=>{
  test.use({viewport:{width,height:width===320?660:844},reducedMotion:width===320?'reduce':'no-preference'})
  test('图库拦住背景滚动；点外侧和 Esc 关闭，同帧重开不丢失新图',async({page},info)=>{
    await product(page);await page.goto('/products/51')
    const trigger=page.getByRole('button',{name:'预览商品主图'})
    await trigger.click()
    const dialog=page.getByRole('dialog',{name:'商品图片预览'}),close=dialog.getByRole('button',{name:'关闭预览'})
    await expect(close).toBeFocused()
    await dialog.getByRole('button',{name:'下一张'}).click()
    await expect(dialog.getByRole('img')).toHaveAttribute('src',second)
    await shot(page,info,'gallery')
    const y=await page.evaluate(()=>scrollY)
    await page.mouse.move(2,2);await page.mouse.wheel(0,500)
    await page.evaluate(()=>new Promise<void>(done=>requestAnimationFrame(()=>requestAnimationFrame(()=>done()))))
    expect(await page.evaluate(()=>scrollY)).toBe(y)
    await page.mouse.click(2,2)
    await expect(dialog).toBeHidden();await expect(trigger).toBeFocused()
    await trigger.press('Enter');await expect(close).toBeFocused()
    // Force the native queued close event to arrive AFTER the next showModal.
    await close.evaluate(btn=>{btn.click();document.querySelector<HTMLButtonElement>('[aria-label="预览商品图片 1"]')!.click()})
    await page.evaluate(()=>new Promise<void>(done=>requestAnimationFrame(()=>requestAnimationFrame(()=>done()))))
    await expect(dialog.getByRole('img')).toHaveAttribute('src',second)
    await page.keyboard.press('ArrowLeft');await expect(dialog.getByRole('img')).toHaveAttribute('src',cover)
    await page.keyboard.press('Escape');await expect(dialog).toBeHidden()
    await page.mouse.wheel(0,500);await expect.poll(()=>page.evaluate(()=>scrollY)).toBeGreaterThan(y)
  })
  test('年龄策略失败可重试，未成年不可 Escape 退出，放行后焦点进入正文',async({page},info)=>{
    const reads=await product(page);let attempts=0
    await page.route('**/api/system/config/site?view=age-confirmation',r=>++attempts===1?
      r.fulfill({status:503,json:{code:503}}):r.fulfill({json:{code:200,data:{age_confirmation_enabled:'true'}}}))
    await page.goto('/products/51')
    await page.getByRole('button',{name:'重新加载'}).click()
    const gate=page.getByRole('dialog')
    await expect(gate.getByRole('heading')).toBeFocused()
    await shot(page,info,'age-confirm')
    const title=await gate.getByRole('heading').boundingBox()
    await page.mouse.move(title!.x+5,title!.y+5);await page.mouse.down()
    await page.mouse.move(title!.x+5,title!.y+145,{steps:8})
    expect(await gate.getAttribute('data-center-dragging')).toBeNull()
    await page.mouse.up();await expect(gate).toBeVisible()
    expect(reads()).toBe(0)
    await gate.getByRole('button',{name:'未满 18 岁',exact:true}).click()
    await page.keyboard.press('Escape');await expect(gate.getByRole('heading',{name:'未满 18 岁暂不可进入'})).toBeFocused()
    expect(reads()).toBe(0)
    await gate.getByRole('button',{name:'返回'}).click()
    await gate.getByRole('button',{name:'已满 18 岁',exact:true}).click()
    await expect(page.getByRole('heading',{name:'训练预约'})).toBeVisible()
    await expect(page.locator('#content')).toBeFocused()
    expect(reads()).toBe(1)
  })
})
test('慢读取有留位骨架；快速重试不闪骨架，有错立即显示且不重放读请求',async({page},info)=>{
  let read=0, release!:()=>void
  const hold=new Promise<void>(r=>{release=r})
  await fixtureApi(page,async r=>{
    expect(new URL(r.request().url()).pathname).toBe('/api/system/content/key/user_agreement')
    if(++read===1){await hold;return r.fulfill({status:503,json:{code:503,msg:'暂不可读'}})}
    return r.fulfill({json:{code:200,data:{configValue:'<p>本地条款已更新。</p>'}}})
  })
  const now=new Date('2026-11-01T12:00:00Z')
  await page.clock.install({time:now});await page.clock.pauseAt(new Date(+now+1000))
  await page.goto('/legal/terms')
  const busy=page.locator('#content [aria-busy=true]')
  await expect(busy).toHaveCount(1)
  const opacity=()=>busy.evaluate(el=>getComputedStyle(el).opacity)
  expect(await opacity()).toBe('0')
  const bounds=await busy.boundingBox()
  await page.clock.runFor(500);expect(await opacity()).toBe('1');expect(await busy.boundingBox()).toEqual(bounds)
  await shot(page,info,'slow-load')
  release();await expect(page.getByRole('alert')).toHaveText(/暂不可读/)
  await page.getByRole('button',{name:'重试'}).click()
  await expect(page.getByRole('article')).toHaveText('本地条款已更新。')
  await expect(busy).toHaveCount(0);expect(read).toBe(2)
})
test('快图直接就绪，失败图保留占位和文本，不影响同页原图',async({page})=>{
  await product(page)
  await page.route('**'+second,r=>r.abort())
  const now=new Date('2026-11-01T12:00:00Z')
  await page.clock.install({time:now});await page.clock.pauseAt(new Date(+now+1000))
  await page.goto('/products/51')
  const hero=page.getByRole('button',{name:'预览商品主图'}),thumb=page.getByRole('button',{name:'预览商品图片 1'})
  await expect(hero.locator('[data-media-state]')).toHaveAttribute('data-media-state','ready')
  expect(await hero.locator('img').evaluate(el=>parseFloat(getComputedStyle(el).transitionDuration))).toBe(0)
  await expect(thumb.locator('[data-media-state]')).toHaveAttribute('data-media-state','unavailable')
  await expect(thumb.getByText('商品图片',{exact:true})).toBeVisible()
  expect((await thumb.boundingBox())!.height).toBeGreaterThan(0)
})
