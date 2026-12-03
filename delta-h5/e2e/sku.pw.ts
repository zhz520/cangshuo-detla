import { test } from './apiFixture'
import { expect,type Route } from '@playwright/test'
const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
test('only an available SKU reaches checkout, which reconciles the server amount and writes one SKU order',async({page})=>{
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','sku-fixture'))
  const posts:unknown[]=[]
  let quoteCount=0
  await page.route('**/api/**',r=>{
    const url=new URL(r.request().url()), p=url.pathname
    if(p.endsWith('/config/site'))return ok(r,{order_purchase_enabled:'true'})
    if(p.endsWith('/app/product/11/skus'))return ok(r,{required:true,items:[
      {id:31,name:'双人一小时',price:'32.50',stock:1},{id:32,name:'三人两小时',price:'63.00',stock:0}]})
    if(p.endsWith('/app/product/11')||p.endsWith('/product/11'))return ok(r,{id:11,name:'测试服务',price:1})
    if(p.endsWith('/order/quote')){
      expect(url.searchParams.get('skuId')).toBe('31')
      return ok(r,{productId:11,productName:'测试服务',skuId:31,skuName:'双人一小时',amount:++quoteCount===1?'32.50':'35.00'})
    }
    if(p.endsWith('/api/order')&&r.request().method()==='POST'){posts.push(r.request().postDataJSON());return ok(r,{id:64})}
    if(p.endsWith('/order/64'))return ok(r,{id:64,status:'PENDING_PAYMENT',amount:35})
    return ok(r,[])
  })
  await page.goto('/products/11')
  await expect(page.getByRole('button',{name:'请选择可售规格'})).toBeDisabled()
  const selector=page.getByLabel('选择规格')
  await expect(selector.locator('option[value="32"]')).toBeDisabled()
  await selector.selectOption('31')
  await expect(page.getByRole('link',{name:'立即购买'})).toHaveAttribute('href','/checkout/11?sku=31')
  await page.getByRole('link',{name:'立即购买'}).click()
  await expect(page.getByText('应付金额 ¥32.50')).toBeVisible()
  await page.getByRole('button',{name:'提交订单'}).click()
  await expect(page.getByRole('alert')).toHaveText('价格已变化，请核对新金额后重新提交')
  expect(posts).toHaveLength(0)
  await page.getByRole('button',{name:'提交订单'}).click()
  await expect(page).toHaveURL(/\/orders\/64\/pay$/)
  expect(posts).toEqual([{productId:'11',skuId:'31',amount:'35.00',quantity:1,extraFields:{}}])
})

test('a sold-out SKU cannot be quoted or ordered by a legacy or forged checkout link',async({page})=>{
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','sku-fixture'))
  let quotes=0,writes=0
  await page.route('**/api/**',r=>{
    const p=new URL(r.request().url()).pathname
    if(p.endsWith('/config/site'))return ok(r,{order_purchase_enabled:'true'})
    if(p.endsWith('/app/product/11/skus'))return ok(r,{required:true,items:[{id:31,name:'双人一小时',price:39,stock:0}]})
    if(p.endsWith('/product/11'))return ok(r,{id:11,name:'测试服务',price:1})
    if(p.endsWith('/order/quote'))quotes++
    if(p.endsWith('/api/order'))writes++
    return ok(r,[])
  })
  await page.goto('/checkout/11?sku=31&spec=伪造名称')
  await expect(page.getByText('当前没有可售规格')).toBeVisible()
  await expect(page.getByRole('button',{name:'提交订单'})).toBeDisabled()
  expect(quotes).toBe(0);expect(writes).toBe(0)
})
