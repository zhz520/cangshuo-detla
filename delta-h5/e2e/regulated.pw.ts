import { expect,type Route } from '@playwright/test'
import { fixtureApi,test } from './apiFixture'
const ok=(route:Route,data:unknown)=>route.fulfill({json:{code:200,data}})
const path=(route:Route)=>new URL(route.request().url()).pathname
const deny=(route:Route)=>route.fulfill({status:404,json:{code:404,msg:'记录不存在'}})
const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII=','base64')
const sampleFile={name:'synthetic.png',mimeType:'image/png',buffer:png}
const first='99000020000101001' // Non-issued placeholder area code for a mock only.
const weights=[7,9,10,5,8,4,2,1,6,3,7,9,10,5,8,4,2]
const fixtureId=first+'10X98765432'[[...first].reduce((t,d,i)=>t+Number(d)*weights[i]!,0)%11]
test.beforeEach(async({page})=>page.addInitScript(()=>{
  localStorage.setItem('delta-h5:session:'+location.host+':user','customer-fixture')
  localStorage.setItem('delta-h5:session:'+location.host+':player','player-fixture')
}))
test('manual KYC needs consent and two private images, and submits using the customer identity only',async({page})=>{
  const sides=new Set<string>();let submitted=false
  await fixtureApi(page,route=>{
    const p=path(route)
    expect(route.request().headers().authorization).toBe('Bearer customer-fixture')
    if(p.endsWith('/identity/status'))return ok(route,{available:true,status:submitted?'PENDING':'NOT_SUBMITTED',autoAvailable:false,hasFrontImage:sides.has('front'),hasBackImage:sides.has('back')})
    if(p.endsWith('/identity/image')){
      expect(route.request().headers()['content-type']).toContain('multipart/form-data; boundary=')
      sides.add(new URL(route.request().url()).searchParams.get('side')!)
      return ok(route,{uploaded:true})
    }
    if(p.endsWith('/identity/submit')){
      expect(sides.size).toBe(2)
      expect(route.request().postDataJSON()).toMatchObject({privacyAccepted:true})
      submitted=true;return ok(route,null)
    }
    throw new Error('Unexpected identity endpoint '+p)
  })
  await page.goto('/#/pages/mine/identity')
  await expect(page.getByLabel('人像面')).toBeDisabled()
  await page.getByRole('checkbox').check()
  await page.getByLabel('人像面').setInputFiles(sampleFile)
  await expect(page.getByLabel('人像面（已上传）')).toBeVisible()
  await expect(page.getByRole('button',{name:'提交人工审核'})).toBeDisabled()
  await page.getByLabel('国徽面').setInputFiles(sampleFile)
  await expect(page.getByLabel('国徽面（已上传）')).toBeVisible()
  await page.getByLabel('真实姓名').fill('测试用户')
  await page.getByLabel('身份证号码').fill(fixtureId)
  await page.getByRole('button',{name:'提交人工审核'}).click()
  await expect(page.getByText('已提交人工审核',{exact:true})).toBeVisible()
  await expect(page.getByLabel('身份证号码')).toHaveCount(0)
  const persisted=await page.evaluate(()=>JSON.stringify([localStorage,sessionStorage,location.href]))
  expect(persisted).not.toContain(fixtureId)
})
test('automated identity denial is shown without falling back to a second paid request',async({page})=>{
  let writes=0
  await fixtureApi(page,route=>{
    const p=path(route)
    if(p.endsWith('/status'))return ok(route,{available:true,status:'NOT_SUBMITTED',autoAvailable:true})
    if(p.endsWith('/auto-verify')){
      writes++
      return route.fulfill({status:422,json:{code:422,msg:'姓名与证件号码不一致，请核对后重试'}})
    }
    throw new Error('Unexpected identity endpoint '+p)
  })
  await page.goto('/account/identity')
  await page.getByRole('checkbox').check()
  await page.getByLabel('真实姓名').fill('测试用户')
  await page.getByLabel('身份证号码').fill(fixtureId)
  await page.getByRole('button',{name:'核验并完成实名'}).click()
  await expect(page.getByRole('alert')).toContainText('姓名与证件号码不一致')
  await expect(page.getByLabel('人像面')).toHaveCount(0)
  expect(writes).toBe(1)
})
test('deposit and payout use the player token; a declined identity match does not create withdrawal',async({page})=>{
  let paid=false,qrWrites=0,attempts=0
  await fixtureApi(page,route=>{
    const p=path(route)
    if(p.endsWith('/system/config/site'))return ok(route,{wx_pay_enabled:'true',wx_pay_official_enabled:'true'})
    expect(route.request().headers().authorization).toBe('Bearer player-fixture')
    if(p.endsWith('/deposit-status'))return ok(route,{needsPayment:!paid,requiredAmount:'60.00',paidAmount:paid?'60.00':'10.00',outstandingAmount:paid?'0.00':'50.00'})
    if(p.endsWith('/earnings/summary'))return ok(route,{balance:'100.00'})
    if(p.endsWith('/player/account'))return ok(route,[{id:13,accountNo:'TEST_ACCOUNT_1234',accountName:'测试名字',type:'BANK',identityMatched:false}])
    if(p.endsWith('/player-deposit/official')){
      expect(route.request().postDataJSON()).toEqual({scene:'WITHDRAW'})
      qrWrites++;return ok(route,{authorizeUrl:'https://open.weixin.qq.com/connect/oauth2/authorize?a=b#wechat_redirect'})
    }
    if(p.endsWith('/player/withdraw') && route.request().method()==='POST'){
      attempts++;expect(paid).toBe(true)
      expect(route.request().postDataJSON()).toEqual({accountId:'13',amount:'40'})
      return route.fulfill({status:409,json:{code:409,msg:'收款姓名和实名认证姓名不一致'}})
    }
    return deny(route)
  })
  await page.goto('/#/pages-player/withdraw/index')
  await expect(page.getByText('还需补缴 ¥50.00')).toBeVisible()
  await expect(page.getByRole('button',{name:'申请提现'})).toHaveCount(0)
  await page.getByRole('button',{name:'微信补缴押金'}).click()
  await expect(page.getByRole('img',{name:'微信押金支付二维码'})).toBeVisible()
  expect(qrWrites).toBe(1)
  paid=true
  await page.getByRole('button',{name:'刷新押金状态'}).click()
  await page.getByLabel('提现金额').fill('40')
  await page.getByLabel('收款账户').selectOption('13')
  const apply=page.getByRole('button',{name:'申请提现'})
  const panel=page.getByRole('dialog',{name:'核对提现申请'})
  await apply.click();await expect(panel).toContainText('¥40');await expect(panel).toContainText('1234')
  await expect(panel.getByRole('button',{name:'取消'})).toBeFocused()
  await page.keyboard.press('Escape');await expect(apply).toBeFocused()
  await expect(page.getByLabel('提现金额')).toHaveValue('40');expect(attempts).toBe(0)
  await apply.click();await panel.getByRole('button',{name:'确认提现'}).click()
  await expect(page.getByRole('alert')).toContainText('收款姓名和实名认证姓名不一致')
  expect(attempts).toBe(1)
})
test('authenticated complaint evidence is retrieved on demand as a revocable blob, not a public URL',async({page})=>{
  let gets=0
  await fixtureApi(page,route=>{
    expect(route.request().headers().authorization).toBe('Bearer customer-fixture')
    const p=path(route)
    if(p.endsWith('/complaint/21'))return ok(route,{complaint:{id:21,orderId:11,type:'服务质量',content:'测试投诉',status:'RESOLVED'},attachments:[{token:'ca1.synthetic_fixture'},{kind:'UNAVAILABLE'}]})
    if(p.endsWith('/attachment/ca1.synthetic_fixture')){gets++;return route.fulfill({body:png,contentType:'image/png'})}
    return deny(route)
  })
  await page.goto('/#/pages/complaint/detail?id=21')
  await expect(page.getByText('测试投诉')).toBeVisible()
  expect(gets).toBe(0)
  await page.getByRole('button',{name:'查看附件 1'}).click()
  await expect(page.getByRole('img',{name:'私有投诉附件'})).toHaveAttribute('src',/^blob:/)
  await expect(page.getByText('附件不可预览',{exact:true})).toBeVisible()
  expect(gets).toBe(1)
})
test('refund is an application, sends no frontend amount, and is not offered again while active',async({page})=>{
  let requested=false,writes=0
  await fixtureApi(page,route=>{
    expect(route.request().headers().authorization).toBe('Bearer customer-fixture')
    const p=path(route)
    if(p.endsWith('/order/33'))return ok(route,{id:33,status:'PAID',amount:'30.00',productName:'测试服务'})
    if(p.endsWith('/progress'))return ok(route,[])
    if(p.endsWith('/refunds') && route.request().method()==='GET')return ok(route,requested?[{id:4,status:'REQUESTED',amount:'30.00'}]:[])
    if(p.endsWith('/refunds')){
      expect(route.request().postDataJSON()).toEqual({reason:'测试原因'})
      requested=true;writes++;return ok(route,null)
    }
    return deny(route)
  })
  await page.goto('/orders/33')
  await page.getByRole('button',{name:'申请退款',exact:true}).click()
  await page.getByRole('textbox',{name:'原因'}).fill('测试原因')
  await page.getByRole('button',{name:'确认申请退款'}).click()
  await expect(page.getByRole('list',{name:'退款申请记录'}).getByText(/待审批/)).toBeVisible()
  await expect(page.getByRole('button',{name:'申请退款',exact:true})).toHaveCount(0)
  expect(writes).toBe(1)
})
