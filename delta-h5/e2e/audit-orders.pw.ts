import { expect, type Page } from '@playwright/test'
import { test } from './apiFixture'

// Every API read is local fixture data. Unexpected requests (including all mutations) fail the test.
type Reads = Record<string, unknown | ((url: URL) => unknown)>
async function fixture(page: Page, reads: Reads, role: 'user'|'player'|'guest'|'anonymous' = 'user') {
  await page.addInitScript(role => {
    if(role==='anonymous')return
    const storage = role === 'guest' ? sessionStorage : localStorage
    storage.setItem('delta-h5:session:'+location.host+':'+role,'audit-fixture')
  },role)
  await page.route('**'+photo,r=>r.fulfill({contentType:'image/png',body:Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII=','base64')}))
  await page.route('**/api/**', async route => {
    const req=route.request(), url=new URL(req.url()), path=url.pathname.slice(4)
    if (path==='/system/config/site' && url.searchParams.get('view')==='age-confirmation') return route.fallback()
    const table:Reads={'/system/config/theme':{id:'default',userSwitchEnabled:'false'},'/system/config/site':{},
      '/workbench/summary':{systemUnread:0,chatUnread:0},
      '/user/lucky-wheel/orders/91':{activityId:null,activityName:'',availableChances:0,prizes:[]},...reads}
    expect(req.method(), path).toBe('GET')
    expect(Object.hasOwn(table,path), path).toBe(true)
    const handler=table[path]
    await route.fulfill({json:{code:200,data:typeof handler==='function'?handler(url):handler}})
  })
}
const photo='/file/audit-proof.png'
async function preview(page:Page,label:string) {
  await page.getByRole('button',{name:'预览'+label+' 1'}).click()
  const d=page.getByRole('dialog')
  await expect(d.getByRole('img')).toHaveAttribute('src',photo)
  await expect.poll(()=>d.locator('img').evaluate((img:HTMLImageElement)=>img.naturalWidth)).toBeGreaterThan(0)
  await page.keyboard.press('Escape')
  await expect(d).not.toBeVisible()
}
const quoteData:Reads={
  '/system/config/site':{order_purchase_enabled:'true'},
  '/product/4':{categoryId:2},'/app/product/4/skus':{required:false,items:[]},
  '/product/category/2/form-fields':[{id:8,fieldLabel:'战区',fieldType:'TEXT',required:1}],
  '/user/game-info/list/2':[{id:3,label:'常用',savedFields:{战区:'东区'}}],
  '/user/coupons/mine':[], '/app/players/categories':[],
  '/order/quote':{productId:4,productName:'训练',baseAmount:10,amount:10.5,priceIncreaseRate:5,priceIncreaseAmount:0.5},
}
test('下单：报价拆分，改回手填不沿用已选资料',async({page})=>{
  await fixture(page,quoteData); await page.goto('/checkout/4')
  await page.getByLabel('已保存资料').selectOption('3')
  await expect(page.getByLabel('战区（必填）')).toHaveValue('东区')
  await page.getByLabel('已保存资料').selectOption('')
  await expect(page.getByLabel('战区（必填）')).toBeEmpty()
  await expect(page.getByText('商品小计 ¥10.00')).toBeVisible()
  await expect(page.getByText(/打手加价.*5%.*0.50/)).toBeVisible()
})
test('复购：旧等级停用须提示，保留有效资料，按当前商品重报',async({page})=>{
  await fixture(page,{...quoteData,'/order/91':{status:'REVIEWED',productId:4,requestedPlayerLevelId:8,amount:1,extraFields:'{"战区":"南区","废弃字段":"旧值"}'}})
  await page.goto('/checkout/repeat/91')
  await expect(page.getByLabel('战区（必填）')).toHaveValue('南区')
  await expect(page.getByLabel('派单方式')).toHaveValue('')
  await expect(page.getByRole('status').filter({hasText:'原选打手等级已不可用'})).toBeVisible()
  await expect(page.getByText('应付金额 ¥10.50')).toBeVisible()
})
const order={id:91,userId:6,status:'IN_PROGRESS',productId:4,productName:'训练',specInfo:'双排',orderNo:'TEST-91',amount:10.5,
  playerId:7,playerName:'甲队员',extraFields:'{"战区":"北区","说明":"<b>原样文本</b>"}',createdAt:'2026-01-10 12:00:00',
  memberTier:'银卡',memberDiscountAmount:2,couponName:'训练券',couponDiscountAmount:1,playerLevelName:'金牌',priceIncreaseRate:5,priceIncreaseAmount:0.5}
test('订单：从列表进入核对下单资料、折扣、接单员和服务凭证',async({page})=>{
  await fixture(page,{'/user/profile':{id:6},'/order/my':{records:[order],pages:1},'/order/91':order,
    '/order/91/progress':[{id:22,type:'PROGRESS',content:'训练完成一局',images:photo+',https://invalid.invalid/not-proof'}],'/order/91/refunds':[]})
  await page.goto('/orders'); await page.getByRole('link',{name:/训练.*TEST-91/}).click()
  const main=page.locator('main')
  for(const value of ['北区','<b>原样文本</b>','银卡','训练券','金牌','甲队员',order.createdAt]) await expect(main).toContainText(value)
  await expect(main.getByRole('button',{name:/预览进度图片/})).toHaveCount(1)
  await preview(page,'进度图片')
})
test('付款：显示服务端期限，微信付款前重查涨价，不发支付请求',async({page})=>{
  let n=0
  await fixture(page,{'/system/config/site':{wx_pay_enabled:'true',wx_pay_official_enabled:'true'},'/user/wallet':{balance:5},
    '/order/91':()=>({status:'PENDING_PAYMENT',amount:++n===1?8:12,payDeadline:'2099-11-10 10:20:30'})})
  await page.goto('/orders/91/pay')
  await expect(page.getByText(/支付截止.*2099-11-10 10:20:30/)).toBeVisible()
  await page.getByRole('button',{name:'微信支付'}).click()
  await expect(page.getByRole('alert')).toContainText('金额已变化')
  await expect(page.getByRole('heading',{name:'¥12.00'})).toBeVisible()
})
test('评价：收到的评价按订单标识区分，站内图片可放大并关闭',async({page})=>{
  await fixture(page,{'/player/profile':{id:7},'/order/review/player/7':{records:[{id:2,orderId:91,rating:4,content:'说明清楚',images:photo}],pages:1}},'player')
  await page.goto('/work/player/reviews')
  await expect(page.getByText('说明清楚')).toBeVisible()
  await expect(page.getByText('订单 ID：91')).toBeVisible()
  await preview(page,'评价图片')
})
test('售后：读退款公开投影，投诉处理与申诉结果不当成实际到账',async({page})=>{
  await fixture(page,{'/order/91':order,'/order/91/progress':[],'/order/91/refunds':[{id:2,status:'CS_REVIEWED',amount:2.1,updatedAt:'2026-02-01 12:00:00',reason:'少一局'}],
    '/order/complaint/32':{complaint:{id:32,orderId:91,type:'服务质量',content:'少一局',expectedResult:'重新服务',status:'APPEAL_RESOLVED',result:'PARTIAL_REFUND',refundAmount:2.1,playerPenalty:'WARNING',appealResult:'维持原处理',resolvedAt:'2026-02-01 11:00:00'}}})
  await page.goto('/orders/91')
  await expect(page.getByRole('list',{name:'退款申请记录'}).getByText('待审批决定 · ¥2.10',{exact:true})).toBeVisible()
  await expect(page.locator('main')).toContainText('2026-02-01 12:00:00')
  await expect(page.getByRole('button',{name:'申请退款'})).toHaveCount(0)
  await page.goto('/complaints/32')
  for(const text of ['期望处理方式：重新服务','退款金额：¥2.10','处罚措施：警告','申诉结果：维持原处理'])await expect(page.locator('main')).toContainText(text)
  await expect(page.getByRole('button',{name:'我要申诉'})).toHaveCount(0)
})
test('客户撤销：只显示本人待审，放弃或核对时已批准不提交；成功后读回终态',async({page})=>{
  const own={id:3,refundNo:'RF-3',status:'REQUESTED',canCancel:true,amount:10.5}
  const others=[{id:4,status:'CS_REVIEWED',canCancel:false},{id:5,status:'PROCESSING',canCancel:true}]
  await fixture(page,{'/order/91':order,'/order/91/progress':[],'/order/91/refunds':()=>[own,...others]})
  let posts=0
  await page.route('**/api/refund/3/cancel',async route=>{
    expect(route.request().method()).toBe('POST')
    posts++;own.status='CANCELLED';own.canCancel=false
    await route.fulfill({json:{code:200,data:own}})
  })
  await page.goto('/orders/91')
  const action=page.getByRole('button',{name:'撤销退款申请',exact:true}), dialog=page.getByRole('dialog',{name:'撤销退款申请？'})
  await expect(action).toHaveCount(1)
  await action.click(); await expect(dialog).toContainText('RF-3')
  await dialog.getByRole('button',{name:'取消',exact:true}).click()
  expect(posts).toBe(0)
  await action.click(); own.status='ADMIN_APPROVED';own.canCancel=false
  await dialog.getByRole('button',{name:'确认撤销'}).click()
  await expect(action).toHaveCount(0); expect(posts).toBe(0)
  own.status='CS_REVIEWED';own.canCancel=true
  await page.reload()
  await action.click(); await dialog.getByRole('button',{name:'确认撤销'}).click()
  await expect(page.getByRole('list',{name:'退款申请记录'})).toContainText('已撤销')
  await expect(action).toHaveCount(0); expect(posts).toBe(1)
})
test('钱包充值：流水备注与正负金额，套餐预计到账不是入账',async({page})=>{
  await fixture(page,{'/user/wallet':{balance:9.9},'/pay/transactions':{records:[{id:7,type:'REFUND',amount:2.1,remark:'订单退款'},{id:8,type:'PAY',amount:-1,remark:'INTERNAL_CODE'}],pages:1},
    '/system/recharge-packages':[{id:'p1',name:'加赠',amount:9.9,bonus:0.2}],'/system/config/site':{wx_pay_enabled:'true',wx_pay_official_enabled:'true'}})
  await page.goto('/wallet')
  await expect(page.getByText('¥9.90',{exact:true})).toBeVisible()
  for(const v of ['订单退款','+¥2.10','−¥1.00'])await expect(page.getByText(v,{exact:true})).toBeVisible()
  await expect(page.getByText('INTERNAL_CODE')).toHaveCount(0)
  await page.getByRole('link',{name:'充值',exact:true}).click()
  await expect(page.getByRole('button',{name:'立即微信充值'})).toBeDisabled()
  await page.getByRole('radio',{name:/预计到账 ¥10.10/}).check()
  await expect(page.getByRole('button',{name:'立即微信充值'})).toBeEnabled()
})
test('客服：只用站点外链；无效地址和内部模式不外跳、不报价',async({page})=>{
  const policy={order_purchase_enabled:'false',order_contact_purchase_enabled:'true',customer_service_mode:'external',customer_service_external_url:'https://support.fixture.test/order'}
  await fixture(page,{'/system/config/site':()=>policy})
  await page.goto('/checkout/4')
  const link=page.getByRole('link',{name:'联系客服',exact:true})
  await expect(link).toHaveAttribute('href',policy.customer_service_external_url)
  for(const [mode,url] of [['external','http://support.fixture.test'],['external','https://support.fixture.test/#fragment'],['internal','https://support.fixture.test/order']]){
    policy.customer_service_mode=mode;policy.customer_service_external_url=url
    await page.reload();await expect(page.getByRole('heading',{name:'仅联系客服购买'})).toBeVisible()
    await expect(link).toHaveCount(0)
    await expect(page.getByRole('button',{name:'提交订单'})).toHaveCount(0)
  }
})
test('付款：倒计时仅提示，设备时间不会取消确认或替服务端决定支付状态',async({page})=>{
  await page.clock.install({time:new Date('2026-11-10T02:20:29Z')})
  await fixture(page,{'/system/config/site':{wx_pay_enabled:'true',wx_pay_official_enabled:'true'},'/user/wallet':{balance:10},
    '/order/91':{status:'PENDING_PAYMENT',amount:8,payDeadline:'2026-11-10 10:20:33'}})
  await page.goto('/orders/91/pay')
  await page.getByRole('button',{name:/余额支付 ·/}).click()
  await expect(page.getByRole('button',{name:'确认余额支付'})).toBeVisible()
  await page.clock.fastForward(6000)
  await expect(page.getByText('按设备时间已到支付截止时间，实际状态以服务器为准。')).toBeVisible()
  await expect(page.getByRole('button',{name:'确认余额支付'})).toBeVisible()
  await page.getByRole('button',{name:'取消',exact:true}).click()
  await expect(page.getByRole('button',{name:/余额支付 ·/})).toBeEnabled()
})
test('售后：可投诉订单填写草稿；已取消订单即使直接进入也不可提交',async({page})=>{
  let status='COMPLETED'
  await fixture(page,{'/order/91':()=>({...order,status})})
  await page.goto('/complaints/new?orderId=91')
  await page.getByLabel('期望处理方式').selectOption('重新服务')
  await page.getByLabel('投诉内容').fill('少完成一局')
  await expect(page.getByRole('button',{name:'提交投诉'})).toBeEnabled()
  status='CANCELLED';await page.reload()
  await expect(page.getByText('订单当前不可投诉。')).toBeVisible()
  await expect(page.getByRole('button',{name:'提交投诉'})).toHaveCount(0)
})
test('查单：未登录查询与已登录绑定使用不同入口，不完整的凭证不能提交',async({page})=>{
  await fixture(page,{},'anonymous')
  await page.goto('/orders/lookup')
  await expect(page.getByRole('button',{name:'查看游客订单'})).toBeDisabled()
  await fixture(page,{})
  await page.reload()
  await page.getByLabel('查单码').fill('Sample1')
  await expect(page.getByRole('button',{name:'绑定游客订单到当前账号'})).toBeDisabled()
  await expect(page.getByRole('button',{name:'查看游客订单'})).toHaveCount(0)
})
