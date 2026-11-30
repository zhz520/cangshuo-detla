import { expect,type Page,type Route } from '@playwright/test'
import { fixtureApi,test } from './apiFixture'

const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
async function mock(page:Page,handle:(r:Route,path:string)=>Promise<unknown>|undefined,role:'player'|'user'='player'){
  await page.setViewportSize({width:320,height:720})
  await page.addInitScript(role=>localStorage.setItem('delta-h5:session:'+location.host+':'+role,'local-audit-'+role),role)
  const writes:string[]=[]
  await fixtureApi(page,r=>{
    const req=r.request(),path=new URL(req.url()).pathname
    if(req.method()!=='GET'){writes.push(path);return r.abort()}
    if(path.startsWith('/api/player/'))expect(req.headers().authorization==='Bearer local-audit-player').toBe(true)
    return handle(r,path)??ok(r,{})
  })
  return writes
}
const noOverflow=(page:Page)=>expect.poll(()=>page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1)).toBe(true)

test('工作台的待处理订单失败可局部重试，不重取钱包、不切接单状态',async({page})=>{
  let orders=0,wallet=0
  const writes=await mock(page,(r,p)=>{
    if(p.endsWith('/player/profile'))return ok(r,{id:5,nickname:'工作台样例',status:'ACTIVE',isOnline:1})
    if(p.endsWith('/player/home')){wallet++;return ok(r,{wallet:{balance:81,totalIncome:135}})}
    if(p.endsWith('/work/my')){orders++;return orders===1?r.fulfill({status:503,json:{code:503,msg:'暂时无法读取待处理订单'}}):
      ok(r,{records:[{id:33,productName:'待接样例',orderNo:'A33'}],pages:1})}
  })
  await page.goto('/work/player')
  const section=page.getByRole('region',{name:'待处理订单'})
  await expect(section.getByRole('alert')).toContainText('暂时无法读取待处理订单')
  await section.getByRole('button',{name:'重试'}).click()
  await expect(section.getByRole('link',{name:/待接样例/})).toHaveAttribute('href','/work/player/orders/33')
  expect([orders,wallet]).toEqual([2,1]);expect(writes).toEqual([])
})

test('协同接替在决定前展示服务端分成；收到和发出不混用操作',async({page})=>{
  const writes=await mock(page,(r,p)=>{
    if(p.endsWith('/invite-list')){
      const sent=new URL(r.request().url()).searchParams.get('type')==='sent'
      return ok(r,sent?[{id:12,orderId:100,playerId:7,toNickname:'候选队友',status:'INVITED',splitType:'FORTY_SIXTY'}]:
        [{id:11,orderId:99,playerId:5,fromNickname:'样例队长',status:'INVITED',replacesParticipantId:'61',splitType:'CUSTOM',splitAmount:'23.40'}])
    }
  })
  await page.goto('/work/player/invites')
  await expect(page.getByText('协同接替邀请')).toBeVisible()
  await expect(page.getByText('待接受',{exact:true})).toBeVisible()
  await expect(page.getByText('队友分成：¥23.40')).toBeVisible()
  await expect(page.getByText('订单：99')).toBeVisible()
  await page.getByRole('button',{name:'接受邀请',exact:true}).click()
  await page.getByRole('button',{name:'取消',exact:true}).click()
  await page.getByRole('button',{name:'发出的'}).click()
  await expect(page.getByText('分成：四六开')).toBeVisible()
  await expect(page.getByRole('button',{name:'接受邀请'})).toHaveCount(0)
  await noOverflow(page);expect(writes).toEqual([])
})

test('收款姓名匹配不是实名审核通过，未匹配/未知均不冒充通过',async({page})=>{
  const writes=await mock(page,(r,p)=>p.endsWith('/player/account')?ok(r,[true,false,null].map((v,i)=>({
    id:i+1,type:'BANK',accountNo:'fixture-account-890'+i,accountName:'样例',identityMatched:v,
  }))):undefined)
  await page.goto('/work/player/accounts')
  await expect(page.getByText('收款姓名已匹配',{exact:true})).toHaveCount(1)
  await expect(page.getByText('收款姓名未匹配',{exact:true})).toHaveCount(1)
  await expect(page.getByText(/已匹配实名|实名已通过|fixture-account-/)).toHaveCount(0)
  await noOverflow(page);expect(writes).toEqual([])
})

test('押金退款对得上付款与退款申请时间，服务端未允许的操作不出现',async({page})=>{
  const writes=await mock(page,(r,p)=>p.endsWith('/refund/context')?ok(r,{
    requiredAmount:100,paidAmount:60,outstandingAmount:40,
    payments:[{paymentId:15,paymentNo:'TEST-P15',amount:60,paidAt:'2026-03-01 13:10',eligible:false,blockReason:'已有退款申请'}],
    history:[{id:42,refundNo:'TEST-R42',amount:60,reason:'样例原因',status:'REFUNDED',createdAt:'2026-03-02 09:00',completedAt:'2026-03-03 11:00'}],
  }):undefined)
  await page.goto('/work/player/deposit/refund')
  await expect(page.getByText('待补缴 ¥40')).toBeVisible()
  for(const label of ['支付时间：2026-03-01 13:10','退款申请号：TEST-R42','申请时间：2026-03-02 09:00','退款完成时间：2026-03-03 11:00'])
    await expect(page.getByText(label)).toBeVisible()
  await expect(page.getByText('已退款',{exact:true})).toBeVisible()
  await expect(page.getByRole('button',{name:/申请原路退款|取消申请/})).toHaveCount(0)
  await noOverflow(page);expect(writes).toEqual([])
})

test('待结算不算到账，冻结不算可提；流水为空不抹掉待结算订单',async({page})=>{
  const writes=await mock(page,(r,p)=>{
    if(p.endsWith('/earnings/summary'))return ok(r,{balance:85,totalIncome:120,frozenAmount:20,pendingIncome:15})
    if(p.endsWith('/earnings/detail'))return ok(r,{records:[],pages:1})
    if(p.endsWith('/earnings/pending'))return ok(r,[{orderId:8,orderNo:'ORDER-P8',productName:'样例陪练',amount:15,releaseAt:'2026-03-05 16:00'}])
    if(p.endsWith('/deposit-status'))return ok(r,{requiredAmount:0,paidAmount:0,outstandingAmount:0,needsPayment:false})
    if(p.endsWith('/player/account'))return ok(r,[])
  })
  await page.goto('/work/player/earnings')
  await expect(page.getByText('冻结金额 ¥20.00')).toBeVisible()
  await expect(page.getByText('可提现 ¥85.00')).toBeVisible()
  await expect(page.getByText('待结算 ¥15.00')).toBeVisible()
  await expect(page.getByText('订单号：ORDER-P8')).toBeVisible()
  await expect(page.getByText('暂无收益流水')).toBeVisible()
  await expect(page.getByText('暂无内容',{exact:true})).toHaveCount(0)
  await page.getByRole('link',{name:'去提现'}).click()
  await expect(page.getByText('冻结金额 ¥20.00')).toBeVisible()
  await expect(page.getByRole('button',{name:'申请提现'})).toBeDisabled()
  await noOverflow(page);expect(writes).toEqual([])
})

test('仅客户身份深链不读取打手资料、收入、邀请或退款上下文',async({page})=>{
  let privateReads=0
  await mock(page,(_r,p)=>{if(p.startsWith('/api/player/'))privateReads++;return undefined},'user')
  for(const path of ['invites','deposit/refund','accounts','earnings','withdraw']){
    await page.goto('/work/player/'+path)
    await expect(page.getByRole('link',{name:'进入打手工作台'})).toBeVisible()
  }
  expect(privateReads).toBe(0)
})

test('打款完成流水标注冻结款去向，只沿服务端给出的提现单号查看结果',async({page})=>{
  const writes=await mock(page,(r,p)=>{
    if(p.endsWith('/earnings/summary'))return ok(r,{balance:80,pendingIncome:0,totalIncome:100,frozenAmount:0})
    if(p.endsWith('/earnings/detail'))return ok(r,{records:[
      {id:9,type:'WITHDRAW_COMPLETE',amount:-20,relatedWithdrawId:'7000000000000000123',balanceBefore:80,balanceAfter:80},
      {id:10,type:'INCOME',amount:15,relatedOrderId:18},
      {id:11,type:'WITHDRAW_REJECT',amount:10},
    ],pages:1})
    if(p.endsWith('/withdraw/7000000000000000123'))return ok(r,{id:'7000000000000000123',amount:20,status:'COMPLETED'})
  })
  await page.goto('/work/player/earnings/detail')
  await expect(page.getByText('提现打款（冻结款支出）')).toBeVisible()
  await expect(page.getByText('来源订单 18')).toBeVisible()
  const receipt=page.getByRole('link',{name:'提现单：7000000000000000123'})
  await expect(receipt).toHaveAttribute('href','/work/player/withdraw/history/7000000000000000123')
  await expect(page.getByRole('link',{name:/^提现单：/})).toHaveCount(1)
  await receipt.click()
  await expect(page.getByRole('heading',{name:'已到账'})).toBeVisible()
  expect(writes).toEqual([])
})
