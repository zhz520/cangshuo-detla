import { expect, test, type Page } from '@playwright/test'
import { join } from 'node:path'

const packages = [
  {id:'standard',name:'战队日常补给',amount:'100.00',bonus:'8.00'},
  {id:'elite',name:'曜金训练套餐',amount:'600.00',bonus:'88.00'},
  {id:'entry',name:'基础补给',amount:'30.00',bonus:'0.00'},
]
const orders = [
  {id:7,orderNo:'FIX-007',status:'PAID',productName:'定向小队 · 精英护航',amount:'1250.00',commissionRate:'0.1000',requiredPlayerCount:3,
    designatedPlayerId:'17',specInfo:'周末三人队',customerMembership:{name:'金卡会员',rank:3},createdAt:'2026-01-01T11:20:00'},
  {id:8,orderNo:'FIX-008',status:'PAID',productName:'标准训练',amount:'10.05',commissionRate:'0.1000',requiredPlayerCount:1},
  {id:9,status:'PAID',productName:'无抽佣快照',amount:10},
]
type Role='player'|'user'
async function isolate(page:Page,origin:string,role:Role,theme:string) {
  expect(new URL(origin).hostname).toBe('127.0.0.1')
  const errors:string[]=[], reads:string[]=[], writes:string[]=[]
  const token='isolated-wallet-hall-'+role
  const model={wallet:true,unknown:false}
  await page.addInitScript(({role,token,origin})=>{
    if(location.origin===origin)localStorage.setItem('delta-h5:session:'+location.host+':'+role,token)
  },{role,token,origin})
  page.on('pageerror',e=>errors.push(e.message))
  // Intercept (do not connect) both the shell socket and Vite's loopback-only HMR socket.
  await page.context().routeWebSocket('**/*',ws=>{
    const u=new URL(ws.url())
    if(u.host!==new URL(origin).host || !(u.pathname==='/ws/chat' || u.pathname==='/'&&u.searchParams.has('token')))errors.push('unexpected websocket')
  })
  await page.context().route('**/*',async r=>{
    const req=r.request(),u=new URL(req.url()),p=u.pathname
    if(u.origin!==origin){errors.push('external request');return r.abort()}
    if(!p.startsWith('/api/'))return r.continue()
    const fail=()=>{errors.push(req.method()+' '+p);return r.fulfill({status:403,json:{code:403}})}
    const pub=p.startsWith('/api/system/')||p==='/api/product/category/tree'
    if(req.headers().authorization!==(pub?undefined:'Bearer '+token))return fail()
    if(req.method()!=='GET'){
      if(!model.unknown || role!=='user' || req.method()!=='POST' || p!=='/api/pay/recharge/official/elite' || req.postData())return fail()
      writes.push(p);return r.abort('connectionreset')
    }
    reads.push(p+u.search)
    let data:unknown
    if(p==='/api/system/config/site') data={age_confirmation_enabled:'false',wx_pay_enabled:'true',wx_pay_official_enabled:'true'}
    else if(p==='/api/system/config/theme') data={id:theme,userSwitchEnabled:'false'}
    else if(p==='/api/system/recharge-packages') data=packages
    else if(role==='user' && p==='/api/user/wallet') data={balance:model.wallet?'29.30':null}
    else if(p==='/api/workbench/summary') data={systemUnread:0,chatUnread:0}
    else if(role==='player' && p==='/api/product/category/tree') data=[{id:1,name:'护航训练',children:[{id:2,name:'小队'}]}]
    else if(role==='player' && p==='/api/player/order/hall') data={records:orders,pages:1}
    else if(role==='player' && p==='/api/player/work/my') data={records:[{...orders[0],status:'CONFIRMED',settleAmount:1125,userId:'14'}],pages:1}
    else if(role==='player' && p==='/api/player/order/7/accept-challenge') data={required:false}
    else return fail()
    return r.fulfill({json:{code:200,data}})
  })
  return {errors,reads,writes,model}
}

async function inspect(page:Page,theme:string,width:number,name:string) {
  await expect(page.locator('html')).toHaveAttribute('data-theme',theme)
  await page.evaluate(()=>document.fonts.ready)
  const layout=await page.evaluate(()=>{
    const main=document.querySelector('main')!
    return {document:document.documentElement.scrollWidth, main:main.scrollWidth,
      clipped:[...main.querySelectorAll('.package-choice,.order-card,.order-value,.summary,.payment-dock button')].filter(e=>{
        const r=e.getBoundingClientRect()
        return r.x<-.5 || r.right>innerWidth+.5 || e.scrollWidth>e.clientWidth+1
      }).map(e=>e.className)}
  })
  expect(layout.document).toBeLessThanOrEqual(width+1);expect(layout.main).toBeLessThanOrEqual(width+1);expect(layout.clipped).toEqual([])
  if(process.env.DELTA_WALLET_HALL_EVIDENCE)await page.screenshot({
    path:join(process.env.DELTA_WALLET_HALL_EVIDENCE,`${name}-${width}-${theme}.png`),animations:'disabled',scale:'css'})
}

for(const width of [320,390])for(const theme of ['default','dark','neumorphism'])test.describe(`${width}px · ${theme}`,()=>{
  test.use({viewport:{width,height:width===320?690:844}, reducedMotion:'reduce'})
  test('充值：真实余额，按价格分档，双列可选，底栏与选择一致',async({page,baseURL})=>{
    const f=await isolate(page,baseURL!,'user',theme)
    await page.goto('/wallet/recharge')
    await expect(page.getByRole('region',{name:'账户余额'})).toContainText('¥29.30')
    const pay=page.getByRole('button',{name:'立即微信充值'})
    await expect(pay).toBeDisabled()
    const cards=page.locator('.package-choice')
    expect(await cards.evaluateAll(xs=>xs.map(x=>(x as HTMLElement).dataset.tier))).toEqual(['plus','premium','base'])
    const [a,b,c]=await cards.evaluateAll(xs=>xs.map(x=>({x:x.getBoundingClientRect().x,y:x.getBoundingClientRect().y})))
    expect(b.x).toBeGreaterThan(a.x);expect(b.y).toBe(a.y);expect(c.x).toBe(a.x);expect(c.y).toBeGreaterThan(a.y)
    await page.getByRole('radio',{name:/曜金训练套餐/}).check()
    const summary=page.locator('.summary')
    await expect(summary).toContainText('实付 ¥600.00');await expect(summary).toContainText('共到账 ¥688.00')
    await pay.click({trial:true})
    const dock=await page.locator('.payment-dock').boundingBox()
    expect(Math.abs(dock!.y+dock!.height-page.viewportSize()!.height)).toBeLessThan(2)
    await inspect(page,theme,width,'recharge')
    expect(f.writes).toEqual([]);expect(f.errors).toEqual([])
  })
  test('大厅、我的记录：多人只显示团队，筛选与接单验证入口仍独立',async({page,baseURL})=>{
    const f=await isolate(page,baseURL!,'player',theme)
    await page.goto('/work/player/hall')
    const cards=page.getByRole('article'),team=cards.first()
    await expect(cards).toHaveCount(3)
    for(const text of ['指定单','3 人协同','千元高额单','金卡会员','周末三人队','团队预计 · 待分配','¥1125.00'])await expect(team.getByText(text,{exact:true})).toBeVisible()
    await expect(team).not.toContainText('预计到手');await expect(cards.nth(1)).toContainText('预计到手 ¥9.04')
    await expect(cards.nth(2).locator('.order-value')).toHaveCount(0);await expect(page.locator('main a[href^="/users/"]')).toHaveCount(0)
    const rects=await cards.evaluateAll(xs=>xs.map(e=>({top:e.getBoundingClientRect().top,bottom:e.getBoundingClientRect().bottom})))
    expect(rects[1].top-rects[0].bottom).toBeGreaterThanOrEqual(8)
    await inspect(page,theme,width,'hall')
    await page.getByRole('link',{name:'护航训练',exact:true}).click()
    await expect.poll(()=>f.reads.some(p=>new URL(p,baseURL).searchParams.get('categoryIds')==='1,2')).toBe(true)
    await team.getByRole('button',{name:'立即接单'}).click()
    await expect(page.getByRole('dialog').getByRole('button',{name:'确认接单'})).toBeEnabled()
    await page.getByRole('dialog').getByRole('button',{name:'取消'}).click()
    await page.goto('/work/player/orders')
    await expect(cards).toHaveCount(1);await expect(team).toContainText('订单结算');await expect(team).not.toContainText('预计到手')
    await expect(team.getByRole('link',{name:/查看详情/})).toHaveAttribute('href','/work/player/orders/7')
    await expect(team.getByRole('link',{name:'查看下单用户主页'})).toHaveAttribute('href','/users/14')
    await expect(team.getByRole('button',{name:'立即接单'})).toHaveCount(0)
    await inspect(page,theme,width,'records')
    expect(f.writes).toEqual([]);expect(f.errors).toEqual([])
  })
})

test('充值请求结果未知：双击只提交一次套餐 ID，锁住选择，仅留流水入口',async({page,baseURL})=>{
  const f=await isolate(page,baseURL!,'user','dark');f.model.wallet=false;f.model.unknown=true
  await page.goto('/wallet/recharge')
  await expect(page.getByRole('region',{name:'账户余额'})).toContainText('暂未读取到余额')
  const radio=page.getByRole('radio',{name:/曜金训练套餐/}), pay=page.getByRole('button',{name:'立即微信充值'})
  await radio.check()
  await pay.evaluate(el=>{(el as HTMLButtonElement).click();(el as HTMLButtonElement).click()})
  await expect(page.getByRole('alert')).toContainText('未能确认充值请求')
  await expect(radio).toBeDisabled();await expect(pay).toHaveCount(0)
  await expect(page.getByRole('link',{name:'查看余额与流水'})).toHaveAttribute('href','/wallet?rechargeReturn=1')
  expect(f.reads.filter(p=>p==='/api/system/recharge-packages')).toHaveLength(2)
  expect(f.writes).toEqual(['/api/pay/recharge/official/elite']);expect(f.errors).toEqual([])
})
