import {homeBootstrap} from './fixtures/homeBootstrap'
import {traceFlight} from './flightTrace'
import { expect,type Page,type Route } from '@playwright/test'
import { fixtureApi,test } from './apiFixture'
const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII=','base64')
const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
const path=(r:Route)=>new URL(r.request().url()).pathname

test('提现凭证用打手身份读同源接口；缩放不重拉，离开撤销临时图像',async({page})=>{
  let proofReads=0,externalReads=0
  await page.addInitScript(()=>{
    localStorage.setItem('delta-h5:session:'+location.host+':user','customer-secret')
    localStorage.setItem('delta-h5:session:'+location.host+':player','proof-owner')
    const revoked:string[]=[]
    Object.assign(window,{__proofRevoked:revoked})
    const revoke=URL.revokeObjectURL
    URL.revokeObjectURL=(url)=>{revoked.push(url);revoke.call(URL,url)}
  })
  await page.route('**/old-receipt.png',r=>{externalReads++;return r.abort()})
  await fixtureApi(page,r=>{
    if(path(r).startsWith('/api/player/withdraw')){
      expect(r.request().headers().authorization).toBe('Bearer proof-owner')
    }
    if(path(r).endsWith('/withdraw/81'))return ok(r,{
      id:81,amount:120,status:'COMPLETED',proofImage:'https://example.com/old-receipt.png',
    })
    if(path(r).endsWith('/withdraw/82'))return ok(r,{id:82,amount:50,status:'REJECTED',rejectReason:'资料需更新'})
    if(path(r).endsWith('/81/proof')){
      proofReads++
      if(proofReads===1)return r.fulfill({status:503,contentType:'text/html',body:'Not a proof image'})
      return r.fulfill({contentType:'image/png',body:png})
    }
    return ok(r,{})
  })
  await page.goto('/work/player/withdraw/history/81')
  await expect(page.getByRole('heading',{name:'已到账',exact:true})).toBeVisible()
  await expect(page.getByText('¥120.00',{exact:true})).toBeVisible()
  const details=page.getByText('提现单号',{exact:true})
  const proofHeading=page.getByRole('heading',{name:'打款凭证',exact:true})
  expect((await details.boundingBox())!.y).toBeLessThan((await proofHeading.boundingBox())!.y)
  await expect(page.getByRole('alert')).toContainText('打款凭证暂不可预览')
  await page.getByRole('button',{name:'重试加载凭证'}).click()
  const thumb=page.getByRole('img',{name:'打款凭证缩略图'})
  await expect(thumb).toHaveAttribute('src',/^blob:/)
  const image=await thumb.getAttribute('src')
  await page.getByRole('button',{name:'预览打款凭证'}).click()
  const dialog=page.getByRole('dialog',{name:'打款凭证预览'})
  await expect(dialog.getByRole('img',{name:'打款凭证原图'})).toHaveAttribute('src',image!)
  await dialog.getByRole('button',{name:'放大'}).click()
  await expect(dialog.getByText('150%')).toBeVisible()
  await dialog.getByRole('button',{name:'关闭'}).click()
  await expect(dialog).not.toBeVisible()
  expect(externalReads).toBe(0)
  expect(proofReads).toBe(2)
  await page.getByRole('button',{name:'返回',exact:true}).click()
  await expect.poll(()=>page.evaluate((image)=>((window as unknown as {__proofRevoked:string[]}).__proofRevoked??[]).includes(image!),image)).toEqual(true)
  await page.goto('/work/player/withdraw/history/82')
  await expect(page.getByRole('heading',{name:'已拒绝',exact:true})).toBeVisible()
  await expect(page.getByText('驳回原因：资料需更新')).toBeVisible()
  await expect(proofHeading).toHaveCount(0)
  expect(proofReads).toBe(2)
})

async function installMediaFixture(page:Page,failedPlayer=false){
  await page.route('**/file/flight-*.png',r=>r.fulfill({contentType:'image/png',body:png}))
  await fixtureApi(page,r=>{
    const p=path(r)
    const site={order_purchase_enabled:'true'}, card={id:41,name:'共享商品',coverImage:'/file/flight-product.png',price:20}
    if(p==='/api/public/bootstrap')return ok(r,homeBootstrap({site,products:[card]}))
    if(p.endsWith('/config/site'))return ok(r,site)
    if(p.endsWith('/product/list'))return ok(r,{records:[card],pages:1})
    if(p.endsWith('/app/product/41'))return ok(r,{product:{id:41,name:'共享商品',coverImage:'/file/flight-product.png',price:20}})
    if(p.endsWith('/app/players'))return ok(r,{records:[{id:5,nickname:'共享打手',avatar:'/file/flight-avatar.png',isOnline:1}],pages:1})
    if(p.endsWith('/app/players/5'))return failedPlayer
      ?r.fulfill({status:503,json:{code:503,msg:'测试加载失败'}})
      :ok(r,{id:5,nickname:'共享打手',avatar:'/file/flight-avatar.png',coverImage:'/file/flight-background.png'})
    return ok(r,[])
  })
}

test('商品图：进详情和返回均有共享元素，运动结束后清理覆盖层',async({page})=>{
  await installMediaFixture(page)
  for(const source of ['/catalog','/']){
    await page.goto(source)
    const card=page.locator('[data-shared-media="product:41"][data-shared-end="card"] img')
    await expect(card).toHaveClass(/loaded/)
    await page.getByRole('link',{name:/共享商品/}).click()
    const forward=page.locator('[data-shared-flight="product:41"][data-shared-direction="forward"]')
    await expect(forward).toBeVisible()
    await expect(forward).toHaveCSS('pointer-events','none')
    if(source==='/'){
      // One painted bitmap moves between crops; two stacked images would double-expose.
      await expect(forward.locator('img')).toHaveCount(1)
      await expect(forward.locator('img')).toHaveCSS('object-fit','fill')
    }
    await expect(forward).toHaveCount(0)
    await expect(page.locator('[data-shared-media="product:41"][data-shared-end="hero"] img')).toBeVisible()
    await page.getByRole('button',{name:'返回',exact:true}).click()
    const back=page.locator('[data-shared-flight="product:41"][data-shared-direction="back"]')
    await expect(back).toBeVisible()
    await expect(back).toHaveCount(0)
    await expect(card).toBeVisible()
    expect(new URL(page.url()).pathname).toEqual(source)
  }
})

test('打手头像和主页背景分离，头像从目录变到详情再回目录',async({page})=>{
  await installMediaFixture(page)
  await page.goto('/players')
  await expect(page.locator('[data-shared-media="player:5"][data-shared-end="card"] img')).toHaveClass(/loaded/)
  await page.getByRole('link',{name:/共享打手/}).click()
  await expect(page.locator('[data-shared-flight="player:5"] img')).toHaveAttribute('src',/flight-avatar/)
  await expect(page.locator('[data-shared-flight="player:5"]')).toHaveCount(0)
  await page.goBack()
  await expect(page.locator('[data-shared-flight="player:5"][data-shared-direction="back"]')).toBeVisible()
  await expect(page.locator('.shared-media-flight')).toHaveCount(0)
  await expect(page.getByRole('link',{name:/共享打手/})).toBeVisible()
})

test('减少动态效果和详情加载失败都不会留下共享元素覆盖层',async({page})=>{
  await installMediaFixture(page,true)
  await page.emulateMedia({reducedMotion:'reduce'})
  await page.goto('/catalog')
  await page.getByRole('link',{name:/共享商品/}).click()
  await expect(page.getByRole('heading',{name:'共享商品'})).toBeVisible()
  await expect(page.locator('.shared-media-flight')).toHaveCount(0)

  await page.emulateMedia({reducedMotion:'no-preference'})
  await page.goto('/players')
  await expect(page.locator('[data-shared-media="player:5"] img')).toHaveClass(/loaded/)
  await page.getByRole('link',{name:/共享打手/}).click()
  await expect(page.getByRole('alert')).toContainText('测试加载失败')
  await expect(page.locator('.shared-media-flight')).toHaveCount(0)
  await page.getByRole('button',{name:'返回',exact:true}).click()
  await expect(page.getByRole('link',{name:/共享打手/})).toBeVisible()
})

test('打手头像实际位图进退连续帧 · 440',async({page})=>{
  await page.setViewportSize({width:440,height:844});await installMediaFixture(page);await page.goto('/players')
  await expect(page.locator('[data-shared-media="player:5"][data-shared-end="card"] img')).toHaveClass(/loaded/)
  await traceFlight(page,'player:5',()=>page.getByRole('link',{name:/共享打手/}).click(),'player-440-in')
  await traceFlight(page,'player:5',()=>page.goBack(),'player-440-out')
})