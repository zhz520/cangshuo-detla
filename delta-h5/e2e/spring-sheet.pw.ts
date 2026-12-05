import {expect} from '@playwright/test'
import {fixtureApi,test} from './apiFixture'

for(const width of [320,390])test('多档购物车：内滚动交接、轻甩、下拉关闭 '+width, async({page,context})=>{
  await page.setViewportSize({width,height:700})
  await page.emulateMedia({reducedMotion:width===320?'reduce':'no-preference'})
  await page.addInitScript(()=>sessionStorage.setItem('delta-h5:cart:guest',JSON.stringify(
    Array.from({length:30},(_,i)=>({product:String(100+i),sku:'3',player:'',title:'本地商品 '+i,spec:'双人'})))))
  await fixtureApi(page,r=>r.fulfill({json:{code:200,data:new URL(r.request().url()).pathname==='/api/app/product/16'
    ?{product:{id:16,name:'当前商品',price:10}}:[]}}))
  await page.goto('/products/16')
  const trigger=page.getByRole('button',{name:'购物车',exact:true}),dlg=page.getByRole('dialog',{name:'购物车'})
  await trigger.click();await expect(dlg).toHaveAttribute('data-detent','2')
  const client=await context.newCDPSession(page), header=dlg.locator('h2'),body=dlg.locator('.ui-overlay-body')
  async function drag(part:typeof header,dy:number,hold=true) {
    const rect=(await part.boundingBox())!, x=rect.x+16,y=rect.y+12
    await client.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x,y}]})
    for(let i=1;i<=8;i++)await client.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x,y:y+dy*i/8}]})
    if(hold)await page.waitForTimeout(110) // release without flick velocity
    await client.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]})
  }
  await body.evaluate(el=>{el.scrollTop=80})
  await drag(body,35)
  await expect(dlg).toHaveAttribute('data-detent','2')
  expect(await body.evaluate(el=>el.scrollTop)).toBeLessThan(80)
  await body.evaluate(el=>{el.scrollTop=15})
  await drag(body,160);await expect(dlg).toHaveAttribute('data-detent','1')
  await drag(header,235);await expect(dlg).toHaveAttribute('data-detent','0')
  await drag(header,-160,false)
  await expect.poll(()=>dlg.getAttribute('data-detent')).toMatch(/^[12]$/)
  await page.keyboard.press('Escape');await expect(trigger).toBeFocused()
  await trigger.click();await expect(dlg).toHaveAttribute('data-detent','2')
  await drag(header,475);await expect(dlg).not.toBeVisible()
  await expect(trigger).toBeFocused()
})
