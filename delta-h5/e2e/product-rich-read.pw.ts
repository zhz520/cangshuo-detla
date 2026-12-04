import {expect} from '@playwright/test'
import {test,fixtureApi} from './apiFixture'

// Only the optional rich text code may fail. Product identity, SKU and purchase
// state must not be remounted on a local retry. Run against the real built chunks.
for (const rich of [false,true]) test(rich?'optional rich text retries locally and keeps the chosen SKU':'plain product skips the rich text module',async({page})=>{
  const chunks=/\/(?:assets\/richText-[\w.-]+\.js|src\/shared\/richText\.ts)(?:\?.*)?$/
  let attempts=0
  await page.route(chunks,r=>{
    attempts++
    return rich&&attempts===1?r.abort('failed'):r.continue()
  })
  await fixtureApi(page,r=>{
    const p=new URL(r.request().url()).pathname
    if(r.request().method()!=='GET')throw Error('No writes expected')
    const data=p.endsWith('/app/product/11')?{id:11,name:'验收商品',price:12.34,detail:rich?'<aside data-unused="x"><strong>使用说明</strong><a href="/terms">服务协议</a><img src="/static/images/home-hero-operator.jpg" alt="服务图片"><table><tr><td>项目</td></tr></table></aside>':''}:p.endsWith('/config/site')?{}:[]
    return r.fulfill({json:{code:200,data}})
  })
  // More specific than the generic default SKU response in the shared API fixture.
  await page.route('**/api/app/product/11/skus',r=>r.fulfill({json:{code:200,data:{required:true,items:[{id:31,name:'预约规格',price:19.9,stock:2}]}}}))
  await page.goto('/products/11')
  await expect(page.getByRole('heading',{name:'验收商品'})).toBeVisible()
  const choose=page.getByLabel('选择规格')
  await choose.tap()
  await page.getByRole('listbox',{name:'选择规格'}).getByRole('option',{name:/预约规格/}).click()
  await expect(page.locator('.product-metrics .price')).toContainText('19.9')
  if(!rich){
    await expect(page.locator('.rich-text')).toHaveCount(0)
    expect(attempts).toBe(0);return
  }
  const alert=page.getByRole('alert').filter({hasText:'商品详情文字未加载'})
  await expect(alert).toBeVisible();await expect(page.locator('.rich-text')).toHaveCount(0)
  await alert.getByRole('button',{name:'重试'}).click()
  await expect(page.locator('.rich-text strong')).toHaveText('使用说明')
  await expect(page.locator('.rich-text a')).toHaveAttribute('href','/terms')
  await expect(page.locator('.rich-text img')).toHaveAttribute('referrerpolicy','no-referrer')
  await expect(page.locator('.rich-text [role="region"] td')).toHaveText('项目')
  await expect(page.locator('.rich-text aside,.rich-text [data-unused]')).toHaveCount(0)
  await expect(page.locator('.product-metrics .price')).toContainText('19.9')
})