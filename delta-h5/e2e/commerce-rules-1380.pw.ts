import { expect, type Page, type Route } from '@playwright/test'
import { test,fixtureApi } from './apiFixture'

test.use({ viewport:{width:390,height:844} })

const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
const aid='demo-order-rules-1380'
const product={id:11,name:'数量校验训练',price:'11.00',currentPrice:'25.00',priceHikeEnabled:true,
  minOrderQuantity:2,maxOrderQuantity:3,displaySales:117,salesCount:17,showSales:true}
const notice='<h3>服务前请知悉</h3><p style="text-align:center;position:fixed"><strong>请预留一小时</strong></p>'
  +'<img src="/file/rules.webp" onerror="window.noticeExecuted=true">'
  +'<a href="javascript:alert(1)">危险链接</a><script>window.noticeExecuted=true</script>'
  +'<img src="/file/%2e%70rivate/hidden.webp"><svg onload="window.noticeExecuted=true"></svg>'
async function signIn(page:Page){await page.addInitScript(token=>localStorage.setItem('delta-h5:session:'+location.host+':user',token),aid)}
async function shop(page:Page, {sku=false,theme='default'}: {sku?:boolean;theme?:string}={}){
  const state={revision:'r1',html:notice,amount:'58.00',rejectNext:false,quotes:[] as URLSearchParams[],writes:[] as unknown[]}
  await signIn(page)
  await fixtureApi(page,r=>{
    const req=r.request(),u=new URL(req.url()),p=u.pathname
    const detail={...product,preOrderNotice:state.html,noticeRevision:state.revision}
    if(p==='/api/app/product/11')return ok(r,{product:detail})
    if(p==='/api/product/11')return ok(r,detail)
    const products=[product,{...product,id:12,name:'隐藏销量商品',displaySales:229,showSales:false}]
    if(p==='/api/public/bootstrap')return ok(r,{site:{site_name:'验收商城',age_confirmation_enabled:'false'},banners:[],categories:[],products})
    if(p==='/api/product/recommend')return ok(r,products)
    if(p==='/api/product/list')return ok(r,{records:products,pages:1})
    if(p==='/api/order/quote'){
      state.quotes.push(u.searchParams)
      return ok(r,{productId:11,productName:product.name,skuId:u.searchParams.get('skuId'),designatedPlayerId:u.searchParams.get('designatedPlayerId'),
        quantity:Number(u.searchParams.get('quantity')),unitPrice:25,amount:state.amount})
    }
    if(p==='/api/order' && req.method()==='POST'){
      state.writes.push(req.postDataJSON())
      if(state.rejectNext){
        state.rejectNext=false;state.amount='66.00'
        return r.fulfill({json:{code:409,msg:'价格已变化，请核对最新金额后重新提交'}})
      }
      return ok(r,{id:99})
    }
    if(p==='/api/order/99')return ok(r,{id:99,status:'PENDING_PAYMENT',amount:state.amount})
    if(p==='/api/app/players/37')return ok(r,{id:37,nickname:'验收陪练',canOrder:true,isOnline:1})
    if(p==='/api/system/config/site')return ok(r,{order_purchase_enabled:'true',age_confirmation_enabled:'false'})
    return ok(r,[])
  })
  await page.route('**/api/system/config/theme',r=>ok(r,{id:theme,userSwitchEnabled:'false'}))
  if(sku)await page.route('**/api/app/product/11/skus',r=>ok(r,{required:true,items:[
    {id:32,name:'余量不足',stock:1,price:8,currentPrice:22},{id:31,name:'双人规格',stock:3,price:9,currentPrice:25},
  ]}))
  await page.route('**/file/rules.webp',r=>r.fulfill({path:'e2e/fixtures/covers/controller.webp',contentType:'image/webp'}))
  return state
}
test('390px 商品详情先确认安全图文，再携带版本和选择进入结算；价格拒绝不自动补单',async({page})=>{
  const state=await shop(page,{sku:true,theme:'dark'})
  await page.goto('/products/11')
  await expect(page.locator('html')).toHaveAttribute('data-theme','dark')
  await expect(page.getByText('117 单')).toBeVisible()
  const pick=page.getByLabel('选择规格')
  await expect(pick.locator('option[value="32"]')).toBeDisabled()
  await pick.selectOption('31')
  await expect(page.locator('.product-metrics .price')).toContainText('25.00')
  const increase=page.getByRole('button',{name:'增加购买数量'})
  await expect(page.getByRole('status',{name:'当前购买数量'})).toHaveText('2')
  expect((await increase.boundingBox())!.width).toBeGreaterThanOrEqual(44)
  await increase.click();await expect(increase).toBeDisabled()
  const count=page.getByRole('status',{name:'当前购买数量'})
  await expect(count).toHaveText('3')
  const decrease=page.getByRole('button',{name:'减少购买数量'})
  await decrease.focus();await decrease.press('Space')
  await expect(count).toHaveText('2')
  await page.emulateMedia({reducedMotion:'reduce'})
  await increase.focus();await increase.press('Enter')
  await expect(count).toHaveText('3')
  await expect(page.locator('.elastic-number-visual')).toHaveCount(0)
  const buy=page.getByRole('link',{name:'立即购买'})
  await buy.click()
  const confirm=page.getByRole('dialog',{name:'下单前提示'})
  await expect(confirm.getByText('请预留一小时')).toBeVisible()
  const image=confirm.getByRole('img',{name:'下单提示图片'})
  await expect(image).toBeVisible()
  await expect.poll(()=>image.evaluate(i=>(i as HTMLImageElement).naturalWidth)).toBeGreaterThan(0)
  await expect(confirm.locator('a')).not.toHaveAttribute('href')
  await expect(confirm.locator('script, svg, [onerror], [onload]')).toHaveCount(0)
  await expect(confirm.locator('.order-notice-content p')).toHaveCSS('position','static')
  await expect(confirm.getByRole('button',{name:'取消'})).toBeFocused()
  await confirm.getByRole('button',{name:'取消'}).click()
  await expect(page).toHaveURL(/\/products\/11$/);expect(state.quotes).toHaveLength(0)
  await buy.click();await confirm.getByRole('button',{name:'我已知晓，继续下单'}).click()
  await expect(page).toHaveURL(/\/checkout\/11\?sku=31&qty=3$/)
  await expect(page.getByText('应付金额 ¥58.00')).toBeVisible()
  await expect(confirm).toHaveCount(0)
  state.rejectNext=true
  await page.getByRole('button',{name:'提交订单'}).click()
  await expect(page.getByRole('alert')).toContainText('价格已变化')
  await expect(page.getByText('应付金额 ¥66.00')).toBeVisible()
  expect(state.writes).toHaveLength(1)
  await page.getByRole('button',{name:'提交订单'}).click()
  await expect(page).toHaveURL(/\/orders\/99\/pay$/)
  expect(state.writes).toEqual([{productId:'11',skuId:'31',quantity:3,noticeRevision:'r1',amount:'58.00',extraFields:{}},
    {productId:'11',skuId:'31',quantity:3,noticeRevision:'r1',amount:'66.00',extraFields:{}}])
})
test('指定打手直链不能跳过提示；提交前遇到新版本须重读，不丢失指定打手',async({page})=>{
  const state=await shop(page)
  await page.goto('/checkout/11?player=37&qty=999')
  const dialog=page.getByRole('dialog',{name:'下单前提示'})
  await expect(dialog).toBeVisible()
  await dialog.getByRole('button',{name:'取消'}).click()
  expect(state.quotes).toHaveLength(0)
  await expect(page.getByRole('button',{name:'提交订单'})).toBeDisabled()
  await page.getByRole('button',{name:'阅读下单提示'}).click()
  await dialog.getByRole('button',{name:'我已知晓，继续下单'}).click()
  await expect(page.getByText('应付金额 ¥58.00')).toBeVisible()
  expect(state.quotes[0]?.get('quantity')).toBe('2')
  expect(state.quotes[0]?.get('designatedPlayerId')).toBe('37')
  state.revision='r2';state.html='<p>更新后的须知</p>'
  await page.getByRole('button',{name:'提交订单'}).click()
  await expect(dialog.getByText('更新后的须知')).toBeVisible()
  expect(state.writes).toHaveLength(0)
  await dialog.getByRole('button',{name:'我已知晓，继续下单'}).click()
  await page.getByRole('button',{name:'提交订单'}).click()
  await expect(page).toHaveURL(/\/orders\/99\/pay$/)
  expect(state.writes).toEqual([{productId:'11',designatedPlayerId:'37',quantity:2,noticeRevision:'r2',amount:'58.00',extraFields:{}}])
})
for(const path of ['/','/catalog'])test('商品列表只展示服务端给定的合并销量 '+path,async({page})=>{
  await shop(page)
  await page.goto(path)
  const shown=page.getByRole('link',{name:/数量校验训练/}).first()
  await expect(shown).toContainText('已售 117 单')
  const hidden=page.getByRole('link',{name:/隐藏销量商品/}).first()
  await expect(hidden).toBeVisible()
  await expect(hidden).not.toContainText('已售')
})
