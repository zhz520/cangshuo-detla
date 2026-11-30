import { expect, test, type Locator, type Page } from '@playwright/test'
import { installMediaReplies, mediaRecords } from './fixtures/overlayCases'

// Default is the local bundle + fixture accounts. Optional loopback integration
// uses only its already-authorized context, never customer media or credentials.
const target=process.env.DELTA_MEDIA_ORIGIN
function localOrigin(raw:string){
  const url=new URL(raw)
  if(!['http:','https:'].includes(url.protocol) || !['localhost','127.0.0.1','[::1]'].includes(url.hostname) ||
    url.username || url.password || url.pathname!=='/' || url.search || url.hash)throw new Error('DELTA_MEDIA_ORIGIN 必须是隔离的本机 origin')
  return url.origin
}
function record(key:keyof typeof mediaRecords){
  if(!target)return String(mediaRecords[key])
  const value=process.env['DELTA_MEDIA_'+key+'_ID']
  if(!value || !/^[1-9]\d{0,18}$/.test(value))throw new Error('此用例需设置已有本地记录 DELTA_MEDIA_'+key+'_ID')
  return value
}
test.use({...(target?{baseURL:localOrigin(target)}:{}),viewport:{width:320,height:640},reducedMotion:'reduce',
  serviceWorkers:'block',trace:'off',screenshot:'off',video:'off'})
test.beforeEach(async({page,context,baseURL})=>{
  // Never send credentials to a remote media host or submit a business operation.
  await context.route('**/*',route=>{
    const req=route.request(),url=new URL(req.url())
    return url.origin===baseURL && ['GET','HEAD','OPTIONS'].includes(req.method())?route.continue():route.abort()
  })
  if(!target)await installMediaReplies(page)
})

const hero=(page:Page)=>page.getByRole('button',{name:'预览商品主图',exact:true})
const media=(page:Page,name:string)=>page.getByRole('dialog',{name,exact:true})
async function decoded(image:Locator){
  await expect.poll(()=>image.evaluate((el:HTMLImageElement)=>el.complete && el.naturalWidth>0)).toBe(true)
}
async function samePhoto(dialog:Locator,button:Locator){
  const source=await button.locator('img').getAttribute('src')
  await expect.poll(()=>dialog.getByRole('img').evaluate((el:HTMLImageElement,src)=>
    el.getAttribute('src')===src && el.complete && el.naturalWidth>0,source)).toBe(true)
}
async function withinScreen(dialog:Locator){
  await expect(dialog).toHaveAttribute('data-presentation','media')
  await expect.poll(()=>dialog.evaluate(el=>{
    const box=el.getBoundingClientRect()
    return box.x>=-1 && box.y>=-1 && box.right<=innerWidth+1 && box.bottom<=innerHeight+1 && el.scrollWidth<=el.clientWidth+1 &&
      document.documentElement.scrollWidth<=document.documentElement.clientWidth+1
  })).toBe(true)
}

test('商品多图：小屏、减少动态、键盘翻页与还焦，拖到空白不是关闭',async({page})=>{
  await page.goto('/products/'+record('PRODUCT'))
  const open=hero(page),second=page.getByRole('button',{name:'预览商品图片 1',exact:true}),d=media(page,'商品图片预览')
  await open.focus();await open.press('Enter')
  const close=d.getByRole('button',{name:'关闭预览',exact:true})
  await expect(close).toBeFocused();await withinScreen(d);await samePhoto(d,open)
  await expect(d).toHaveCSS('animation-name','none')
  expect(await d.evaluate(el=>getComputedStyle(el,'::backdrop').animationName)).toBe('none')
  await page.keyboard.press('Tab')
  expect(await d.evaluate(el=>el.contains(document.activeElement))).toBe(true)
  await page.keyboard.press('ArrowRight');await samePhoto(d,second)
  await expect(d.locator('.controls [aria-live]')).toHaveText(/^2 \/ /)
  await page.keyboard.press('ArrowLeft');await samePhoto(d,open)
  await expect(d.getByRole('button',{name:'上一张'})).toBeDisabled()
  const stage=(await d.locator('.stage').boundingBox())!,box=(await d.boundingBox())!
  await page.mouse.move(stage.x+stage.width/2,stage.y+stage.height/2)
  await page.mouse.down();await page.mouse.move(box.x+box.width/2,box.y+2,{steps:8});await page.mouse.up()
  await expect(d).toBeVisible();await samePhoto(d,open)
  await page.keyboard.press('Escape');await expect(open).toBeFocused()
  await second.click();await samePhoto(d,second)
  await page.mouse.click(box.x+2,box.y+2);await expect(d).toBeHidden();await expect(second).toBeFocused()
})

test('商品原图失败：重试原地址，不改预览尺寸或打开位置',async({page})=>{
  await page.goto('/products/'+record('PRODUCT'))
  const open=hero(page),d=media(page,'商品图片预览')
  const src=await open.locator('img').evaluate((img:HTMLImageElement)=>img.src)
  const onlyOriginal=(url:URL)=>url.href===src
  await page.route(onlyOriginal,r=>r.abort('failed'))
  await page.reload();await open.click()
  await expect(d.getByRole('status')).toHaveText('原图暂时无法显示')
  const size=()=>d.evaluate(el=>[el.clientWidth,el.clientHeight]),before=await size()
  await page.unroute(onlyOriginal)
  await d.getByRole('button',{name:'重新加载图片'}).click()
  const recovered=d.getByRole('img')
  await decoded(recovered)
  expect(await recovered.evaluate((el,source)=>(el as HTMLImageElement).src===source,src)).toBe(true)
  expect(await size()).toEqual(before)
  await expect(d.getByRole('button',{name:'关闭预览'})).toBeFocused()
  await page.keyboard.press('Escape');await expect(open).toBeFocused()
})

test('无图商品保留缺图态，没有可打开的空预览',async({page})=>{
  await page.goto('/products/'+record('EMPTY_PRODUCT'))
  const empty=page.getByText('暂无商品图片',{exact:true})
  await expect(empty).toBeVisible();await expect(hero(page)).toHaveCount(0)
  await empty.click();await expect(page.locator('dialog:modal')).toHaveCount(0)
})

test('服务评价：预览属于点中的评价，关闭回到该缩略图',async({page})=>{
  await page.goto('/products/'+record('REVIEW_PRODUCT'))
  const region=page.getByRole('region',{name:'服务评价'}),buttons=region.getByRole('button',{name:/^预览评价图片 /})
  await expect(region.getByRole('article').first()).toBeVisible()
  if(!await buttons.count())await region.getByRole('button',{name:'查看全部'}).click()
  const open=buttons.last(),d=media(page,'评价图片预览')
  await open.click();await withinScreen(d);await samePhoto(d,open)
  await d.getByRole('button',{name:'关闭预览'}).click();await expect(open).toBeFocused()
})

test('打手相册：单一图库保留滑动翻页，预览中浏览器返回卸载弹层',async({page})=>{
  await page.emulateMedia({reducedMotion:'no-preference'})
  await page.setViewportSize({width:390,height:740})
  await page.goto('/players')
  const from=await page.evaluate(()=>performance.timeOrigin)
  await page.locator('a.player-link[href="/players/'+record('PLAYER')+'"]').click()
  const thumbnails=page.getByRole('button',{name:/^预览打手相册第 /}),second=thumbnails.nth(1),d=media(page,'打手相册预览')
  await second.click();await expect(page.locator('dialog[aria-label="打手相册预览"]')).toHaveCount(1)
  await samePhoto(d,second);await withinScreen(d)
  await d.getByRole('button',{name:'上一张'}).click();await samePhoto(d,thumbnails.first())
  const box=(await d.locator('.stage').boundingBox())!,y=box.y+box.height/2
  await page.mouse.move(box.x+box.width*.8,y);await page.mouse.down()
  await page.mouse.move(box.x+box.width*.2,y,{steps:8});await page.mouse.up()
  await samePhoto(d,second);await expect(d.locator('.controls [aria-live]')).toHaveText(/^2 \/ /)
  await page.setViewportSize({width:568,height:320});await withinScreen(d)
  await page.keyboard.press('Escape');await expect(second).toBeFocused()
  await second.press('Enter');await expect(d).toBeVisible()
  await page.goBack();await expect(page).toHaveURL(url=>url.pathname==='/players')
  await expect(page.locator('dialog[aria-label="打手相册预览"]')).toHaveCount(0)
  await expect(page.locator('dialog:modal')).toHaveCount(0)
  expect(await page.evaluate(()=>performance.timeOrigin)).toBe(from)
})

test('提现凭证：受控重试、同一 blob 缩放与还焦，离开详情后原 URL 不再可读',async({page,baseURL})=>{
  const path='/work/player/withdraw/history',id=record('WITHDRAW'),endpoint='/api/player/withdraw/'+id+'/proof'
  let reads=0,cleanRequest=true
  await page.route(url=>url.origin===baseURL && url.pathname===endpoint,route=>{
    const req=route.request()
    cleanRequest &&= req.method()==='GET' && !new URL(req.url()).search
    return ++reads===1?route.abort('failed'):route.fallback()
  })
  await page.goto(path)
  const from=await page.evaluate(()=>performance.timeOrigin)
  await page.locator('nav[aria-label="提现记录"] a[href="'+path+'/'+id+'"]').click()
  await expect(page.getByRole('region',{name:'打款凭证',exact:true}).getByRole('alert')).toContainText('打款凭证暂不可预览')
  await page.getByRole('button',{name:'重试加载凭证'}).click()
  const open=page.getByRole('button',{name:'预览打款凭证',exact:true}),thumb=open.locator('img'),d=media(page,'打款凭证预览')
  await decoded(thumb)
  // Keep the URL in the page, never serialize the URL, image bytes, or credentials to a report.
  const blob=await thumb.evaluateHandle((el:HTMLImageElement)=>({src:el.src}))
  expect(await blob.evaluate(({src})=>src.startsWith('blob:'+location.origin+'/'))).toBe(true)
  const readable=()=>blob.evaluate(async({src})=>{try{return (await fetch(src)).ok}catch{return false}})
  expect(await readable()).toBe(true)
  await open.press('Enter');await withinScreen(d)
  await expect(d.getByRole('button',{name:'关闭打款凭证预览'})).toBeFocused()
  const image=d.getByRole('img',{name:'打款凭证原图'})
  await decoded(image)
  expect(await image.evaluate((el,handle)=>(el as HTMLImageElement).src===handle.src,blob)).toBe(true)
  await d.getByRole('button',{name:'放大'}).click();await expect(d.getByText('150%')).toBeVisible()
  await page.keyboard.press('Escape');await expect(open).toBeFocused()
  await expect(page.locator('img[alt="打款凭证原图"]')).toHaveCount(0)
  await open.click();await expect(d.getByText('100%')).toBeVisible()
  await page.goBack();await expect(page).toHaveURL(url=>url.pathname===path)
  await expect(page.locator('dialog:modal')).toHaveCount(0)
  expect(await page.evaluate(()=>performance.timeOrigin)).toBe(from)
  await expect.poll(readable).toBe(false);await blob.dispose()
  expect(reads).toBe(2);expect(cleanRequest).toBe(true)
})
