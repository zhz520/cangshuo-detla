import { expect, type Page, type Locator, type TestInfo } from '@playwright/test'
import { execFileSync } from 'node:child_process'
import { mkdir } from 'node:fs/promises'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { test } from './apiFixture'

type Role = 'user' | 'player' | 'guest'
type Theme = 'default' | 'dark' | 'neumorphism'
type Read = { data: unknown; role?: Role }
const themeFor = (width:number):Theme => width===320 ? 'default' : 'dark'
const asset = (file:string) => fileURLToPath(new URL(file,import.meta.url))
const records = (rows:unknown[]) => ({records:rows,pages:1})

test('全路由、视图、组件调用者与回归清单未漂移', () => {
  execFileSync(process.execPath,[asset('../scripts/ui-inventory.mjs'),'--check'],{encoding:'utf8'})
})

// Intercept data only. No synthetic page, style injection, component mounting or replacement HTML.
// Body/headers stay out of diagnostics. Every business write, undeclared read or wrong scope fails.
async function reads(page:Page, theme:Theme, routes:Record<string,Read | ((query:URLSearchParams)=>Read)>, roles:Role[] = []) {
  await page.addInitScript((roles:Role[]) => {
    for (const role of roles) {
      const store=role==='guest'?sessionStorage:localStorage
      store.setItem('delta-h5:session:'+location.host+':'+role,'subpage-fixture-'+role)
    }
  },roles)
  await page.route('**/api/**', async route=>{
    const req=route.request(), url=new URL(req.url()), path=url.pathname
    if (path==='/api/system/config/site' && url.searchParams.get('view')==='age-confirmation') return route.fallback()
    const fixture = path==='/api/system/config/theme' ? {data:{id:theme,userSwitchEnabled:'false'},role:undefined}
      : path==='/api/system/config/site' && !routes[path] ? {data:{},role:undefined} : routes[path]
    expect(req.method(), path+' must be read-only').toBe('GET')
    expect(fixture, 'Undeclared fixture: '+path).toBeDefined()
    const result = typeof fixture==='function' ? fixture(url.searchParams) : fixture
    const expected = result.role ? 'Bearer subpage-fixture-'+result.role : undefined
    expect(req.headers().authorization===expected,'Unexpected identity: '+path).toBe(true)
    return route.fulfill({json:{code:200,data:result.data}})
  })
}

// DOM text alone can still pass with nowrap, ellipsis or a two-line clamp on the detail.
async function expectWrappedParagraph(paragraph:Locator) {
  await expect(paragraph).toBeVisible()
  const layout=await paragraph.evaluate(el=>{
    const range=document.createRange()
    range.selectNodeContents(el)
    const fragments=[...range.getClientRects()], box=el.getBoundingClientRect()
    return {lines:new Set(fragments.map(r=>Math.round(r.bottom))).size,
      fits:fragments.every(r=>r.left>=box.left-1 && r.right<=box.right+1 && r.bottom<=box.bottom+1)}
  })
  expect(layout.lines,'Long text should wrap').toBeGreaterThan(1)
  expect(layout.fits,'All text should fit inside its paragraph').toBe(true)
}
async function mediaIsInColor(img:Locator, source:string) {
  await expect(img).toBeVisible()
  await expect(img).toHaveAttribute('src',source)
  await expect.poll(()=>img.evaluate(node=>node instanceof HTMLImageElement && node.complete && node.naturalWidth>0)).toBe(true)
  await expect.poll(()=>img.evaluate(node=>Number(getComputedStyle(node).opacity))).toBeGreaterThan(0)
  const altered=await img.evaluate(node=>{
    for (let el:Element|null=node; el; el=el.parentElement) {
      const style=getComputedStyle(el)
      const recolored=[...style.filter.matchAll(/(grayscale|saturate|sepia|invert|hue-rotate)\(([^)]+)\)/g)]
        .some(([,fn,value])=>parseFloat(value)!==(fn==='saturate'?(value.endsWith('%')?100:1):0))
      if (recolored || ['luminosity','saturation','color','hue'].includes(style.mixBlendMode))
        return [el.tagName,style.filter,style.mixBlendMode]
    }
    return []
  })
  expect(altered,'Do not desaturate the media or its ancestors').toEqual([])
}

async function inspectView(page:Page, name:string, control:Locator, info:TestInfo, theme:Theme) {
  await expect(page.locator('[data-view]')).toHaveAttribute('data-view',name)
  await expect(page.locator('html')).toHaveAttribute('data-theme',theme)
  await expect(control).toBeEnabled()
  await control.click({trial:true}) // Includes scroll, stability, enabled state and hit testing (not just display).
  await page.evaluate(async()=>{await document.fonts.ready})
  const width=page.viewportSize()!.width
  const geometry=await control.evaluate(el=>{
    const r=el.getBoundingClientRect(), main=document.querySelector('main')!
    const clipped:string[]=[]
    for(let parent=el.parentElement; parent; parent=parent.parentElement){
      if(getComputedStyle(parent).overflowX==='visible')continue
      const box=parent.getBoundingClientRect()
      if(r.left<box.left-1 || r.right>box.right+1)clipped.push(parent.tagName)
    }
    return {left:r.left,right:r.right,width:r.width,height:r.height,clipped,
      documentWidth:Math.max(document.documentElement.scrollWidth,document.body.scrollWidth),
      // Detect clipping even when the shell has overflow-x:hidden.
      mainWidth:Math.max(main.clientWidth,main.scrollWidth)}
  })
  for(const w of [geometry.documentWidth,geometry.mainWidth,geometry.right]) expect(w,name+' overflows on '+width).toBeLessThanOrEqual(width+1)
  expect(geometry.left,name+' control clipped on the left').toBeGreaterThanOrEqual(-1)
  expect(geometry.clipped,name+' action clipped by an ancestor').toEqual([])
  expect(Math.min(geometry.width,geometry.height)).toBeGreaterThan(0)
  const dir=process.env.DELTA_VISUAL_DIR && join(process.env.DELTA_VISUAL_DIR,'subpages',String(width))
  if(dir) await mkdir(dir,{recursive:true})
  const png=await page.screenshot({path:dir?join(dir,name+'.png'):undefined,animations:'disabled',scale:'css'})
  await info.attach(name+'-'+width,{body:png,contentType:'image/png'})
}

for (const width of [320,390]) test.describe('用户端真实子页 · '+width,()=>{
  const theme=themeFor(width)
  test.use({viewport:{width,height:width===320?660:844},reducedMotion:'reduce'})

  test('订单：窄屏多操作、按状态查询、进入详情并退出取消确认',async({page},info)=>{
    const paid={id:301,userId:51,productName:'四人协作游戏服务 · 指定队伍',amount:19.9,status:'CONFIRMED',playerId:71,playerName:'本地协作队长',orderNo:'UI301',createdAt:'2026-11-25T09:20:00'}
    const due={id:302,userId:51,productName:'双人服务 · 自选规格',amount:9.9,status:'PENDING_PAYMENT',orderNo:'UI302',specInfo:'双人 / 晚间'}
    const statuses:Array<string|null>=[]
    await reads(page,theme,{
      '/api/user/profile':{role:'user',data:{id:51}},
      '/api/workbench/summary':{role:'user',data:{systemUnread:0,chatUnread:0}},
      '/api/order/my':q=>{
        statuses.push(q.get('status'));return {role:'user',data:records(q.get('status')==='PENDING_PAYMENT'?[due]:[paid,due])}
      },
      '/api/order/302':{role:'user',data:due},
      '/api/order/302/progress':{role:'user',data:[{id:12,content:'订单已创建',type:'CREATED'}]},
      '/api/order/302/refunds':{role:'user',data:[]},
    },['user'])
    await page.goto('/orders')
    const actions=page.getByRole('article').filter({hasText:paid.productName}).getByRole('navigation',{name:'订单操作'})
    for(const [label,href] of [['再次下单','/checkout/repeat/301'],['聊天','/messages/by-order/301'],['去评价','/reviews/new?orderId=301']]){
      const a=actions.getByRole('link',{name:label});await expect(a).toHaveAttribute('href',href);await a.click({trial:true})
    }
    await inspectView(page,'orders',actions.getByRole('link',{name:'去评价'}),info,theme)
    await page.getByRole('navigation',{name:'订单状态'}).getByRole('link',{name:'待支付'}).click()
    await expect.poll(()=>statuses).toContain('PENDING_PAYMENT')
    await expect(actions).toHaveCount(0)
    await page.getByRole('link').filter({hasText:due.productName}).click()
    await expect(page).toHaveURL(/\/orders\/302$/)
    const pay=page.getByRole('region',{name:'订单操作'}).getByRole('link',{name:'去支付'})
    await expect(pay).toHaveAttribute('href','/orders/302/pay')
    await expect(page.getByText('订单已创建',{exact:true})).toBeAttached()
    await expect(page.getByText('规格：双人 / 晚间')).toBeVisible()
    await expect(page.locator('article .price')).toHaveText('¥9.90')
    await inspectView(page,'order',pay,info,theme)
    await page.getByRole('button',{name:'取消订单',exact:true}).click()
    const form=page.locator('form').filter({has:page.getByRole('button',{name:'确认取消订单'})})
    await form.getByRole('button',{name:'返回'}).click()
    await expect(form).toHaveCount(0);await expect(pay).toBeVisible()
  })

  test('商品主图：服务端标题、原彩色预览和关闭',async({page},info)=>{
    const cover='/file/subpage-cover.webp'
    await page.route('**'+cover,r=>r.fulfill({path:asset('./fixtures/covers/escort.webp'),contentType:'image/webp'}))
    await reads(page,theme,{
      '/api/system/config/site':{data:{order_purchase_enabled:'true'}},
      '/api/app/product/41':{data:{id:41,name:'双人护航 · 晚间训练专场',price:'39.90',coverImage:cover}},
      '/api/product/flash-sale/active':{data:{active:false}},
      '/api/app/product/41/skus':{data:{required:false,items:[]}},
      '/api/order/review/product/41':{data:records([])},
    })
    await page.goto('/products/41')
    await expect(page.getByRole('heading',{name:'双人护航 · 晚间训练专场'})).toBeVisible()
    const hero=page.getByRole('button',{name:'预览商品主图'})
    await mediaIsInColor(hero.locator('img'),cover)
    await hero.click()
    const dialog=page.getByRole('dialog',{name:'商品图片预览'}), close=dialog.getByRole('button',{name:'关闭预览'})
    await mediaIsInColor(dialog.getByRole('img'),cover)
    await inspectView(page,'product',close,info,theme)
    await close.click()
    await expect(dialog).not.toBeVisible()
  })

  test('收藏切换到关注：展示独立返回的头像与目标打手',async({page},info)=>{
    const avatar='/file/subpage-player.webp'
    await page.route('**'+avatar,r=>r.fulfill({path:asset('../public/static/images/demo-player-xinghe.webp'),contentType:'image/webp'}))
    await reads(page,theme,{
      '/api/user/favorites':{role:'user',data:records([{id:1,name:'已下架的训练服务',status:0}])},
      '/api/user/follows':{role:'user',data:records([{id:9,nickname:'星河 · 周末训练小队',avatar}])},
    },['user','player'])
    await page.goto('/account/library')
    await expect(page.getByRole('heading',{name:/已下架的训练服务/})).toBeVisible()
    await page.getByRole('button',{name:'打手关注'}).click()
    const link=page.getByRole('link',{name:'星河 · 周末训练小队'})
    await expect(link).toHaveAttribute('href','/players/9')
    await mediaIsInColor(page.getByRole('article').filter({has:link}).locator('img'),avatar)
    const remove=page.getByRole('button',{name:'取消关注',exact:true})
    await inspectView(page,'library',remove,info,theme)
    await remove.click()
    await expect(page.getByRole('button',{name:'确认取消关注'})).toBeVisible()
  })

  test('公开公告：从通知分类进入，展开真实富文本',async({page},info)=>{
    await reads(page,theme,{
      '/api/system/notice/active':{data:[{id:5,title:'本周服务时段与双人组队安排',content:'<p>周六晚间开放训练预约。</p>'}]},
    })
    await page.goto('/inbox')
    await page.getByRole('link',{name:'平台公告'}).click()
    await expect(page).toHaveURL(/\/inbox\?section=announcements$/)
    const summary=page.getByRole('button',{name:/本周服务时段与双人组队安排/})
    await summary.click()
    await expect(page.getByText('周六晚间开放训练预约。')).toBeVisible()
    const reader=page.getByRole('dialog')
    await inspectView(page,'inbox',reader,info,theme)
    await reader.getByRole('button',{name:'我知道了'}).click()
    await expect(page.getByText('周六晚间开放训练预约。')).toBeHidden()
    await summary.press('Enter')
    await expect(page.getByText('周六晚间开放训练预约。')).toBeVisible()
  })

  test('游客下单：长标签表单可填写，从结算页进入租户协议而不提交订单',async({page},info)=>{
    const label='预约时段和需要队友提前了解的服务要求'
    await reads(page,theme,{
      '/api/system/config/site':{data:{order_purchase_enabled:'true',order_guest_checkout_enabled:'true',wx_pay_enabled:'true',wx_pay_official_enabled:'true'}},
      '/api/product/23':{data:{categoryId:4}},
      '/api/app/product/23/skus':{data:{required:false,items:[]}},
      '/api/product/category/4/form-fields':{data:[{id:9,fieldLabel:label,fieldType:'TEXTAREA',required:true}]},
      '/api/order/quote':{data:{productId:23,amount:'28.75',productName:'晚间训练预约'}},
      '/api/system/content/key/user_agreement':{data:{configValue:'<p>预约训练前请确认服务时段。</p>'}},
    })
    await page.goto('/checkout/23')
    await expect(page.getByText('应付金额 ¥28.75')).toBeVisible()
    const note=page.getByLabel(new RegExp(label))
    await note.fill('周六晚间，请预留热身时间。')
    await expect(note).toHaveValue('周六晚间，请预留热身时间。')
    await inspectView(page,'checkout',note,info,theme)
    await expect(page.getByRole('checkbox')).not.toBeChecked()
    await page.getByRole('link',{name:'用户协议',exact:true}).click()
    await expect(page.getByRole('article')).toHaveText('预约训练前请确认服务时段。')
    const back=page.getByRole('button',{name:'返回',exact:true})
    await inspectView(page,'terms',back,info,theme)
    await back.click()
    await expect(page.getByText('应付金额 ¥28.75')).toBeVisible()
  })

  test('支付：实际订单金额，取消余额确认不产生支付请求',async({page},info)=>{
    await reads(page,theme,{
      '/api/system/config/site':{data:{wx_pay_enabled:'false'}},
      '/api/order/55':{role:'user',data:{id:55,status:'PENDING_PAYMENT',amount:width===320?32.5:'32.50'}},
      '/api/user/wallet':{role:'user',data:{balance:width===320?49:'49.00'}},
    },['user','player'])
    await page.goto('/orders/55/pay')
    await expect(page.getByRole('heading',{name:'¥32.50'})).toBeVisible()
    const balance=page.getByRole('button',{name:/余额支付.*49\.00/})
    await balance.click()
    const cancel=page.getByRole('button',{name:'取消',exact:true})
    await expect(page.getByText('确认从余额支付 ¥32.50？')).toBeVisible()
    await inspectView(page,'order-payment',cancel,info,theme)
    await cancel.click()
    await expect(balance).toBeVisible()
    await expect(page.getByRole('button',{name:'确认余额支付'})).toHaveCount(0)
  })

  test('客户投诉：翻页进入指定工单，分别展示处理结果、客服文字回复和申诉原因',async({page},info)=>{
    const firstPage=Array.from({length:20},(_,i)=>({id:201+i,orderId:401+i,type:'服务态度',status:'PENDING',content:'待核对的预约记录 '+(i+1)}))
    const content='本地训练预约分两段进行，第二段未按约定开始。请按演练记录核对：LocalTrainingSessionReferenceForTheSecondWeekendPracticeSlot。'
    const resultReason='已核对两段预约，第二段可重新安排。\n请保留原记录中的 <下午场> 标记，确认后沿用原有训练时长。'
    const appealReason='已看到重新服务的处理结果，但补约时段仍然不符。希望保留原先的周末下午时段，请核对本地回执：WeekendPracticeFollowUpReferenceForTheAfternoonSession。'
    const ticket={id:181,orderId:381,type:'服务质量',status:'APPEALING',content}
    const other={id:183,orderId:383,type:'其他',status:'PROCESSING',content:'另一条训练记录正在核对。'}
    await reads(page,theme,{
      '/api/order/complaint/my':query=>{
        const num=query.get('pageNum')
        expect(['1','2']).toContain(num)
        expect(query.get('pageSize')).toBe('20')
        return {role:'user',data:{records:num==='1'?firstPage:[other,ticket],pages:2}}
      },
      '/api/order/complaint/181':{role:'user',data:{complaint:{...ticket,result:'REDO',resultReason,appealReason}}},
    },['user','guest','player'])
    await page.goto('/complaints')
    const prev=page.getByRole('button',{name:'上一页'}), next=page.getByRole('button',{name:'下一页'})
    const first=page.getByRole('link').filter({has:page.getByText(firstPage[0].content,{exact:true})})
    await expect(first.getByText('待处理',{exact:true})).toBeVisible()
    await expect(prev).toBeDisabled()
    await next.click()
    const item=page.getByRole('link',{name:/服务质量.*申诉中/})
    await expect(page.getByRole('link',{name:/其他.*处理中/}).getByText(other.content,{exact:true})).toBeVisible()
    await expect(item).toHaveAttribute('href','/complaints/181')
    await expect(item.getByText(content,{exact:true})).toBeVisible()
    await expect(prev).toBeEnabled()
    await expect(next).toBeDisabled()
    await inspectView(page,'complaints',item,info,theme)
    await item.click()
    await expect(page).toHaveURL(/\/complaints\/181$/)
    await expect(page.getByRole('heading',{name:ticket.type})).toBeVisible()
    await expect(page.getByText('申诉中',{exact:true})).toBeVisible()
    await expectWrappedParagraph(page.getByText(content,{exact:true}))
    await expect(page.getByText('处理结果：重新服务',{exact:true})).toBeVisible()
    await expectWrappedParagraph(page.getByText('处理说明：'+resultReason,{exact:true}))
    await expectWrappedParagraph(page.getByText('申诉原因：'+appealReason,{exact:true}))
    await expect(page.getByRole('button',{name:'我要申诉'})).toHaveCount(0)
    const back=page.getByRole('link',{name:'查看投诉记录'})
    await inspectView(page,'complaint-detail',back,info,theme)
    await back.click()
    await expect(page).toHaveURL(/\/complaints$/)
    await expect(page.getByText(firstPage[0].content,{exact:true})).toBeVisible()
  })

  test('客户投诉：查单游客用自己的身份打开已解决记录，只填写申诉草稿',async({page})=>{
    const ticket={id:182,orderId:382,type:'服务态度',status:'RESOLVED',content:'本地游客的预约时段有误。'}
    await reads(page,theme,{
      '/api/order/complaint/my':{role:'guest',data:records([ticket])},
      '/api/order/complaint/182':{role:'guest',data:{complaint:{...ticket,result:'FULL_REFUND'}}},
    },['guest','player'])
    await page.goto('/complaints')
    await page.getByRole('link',{name:/本地游客的预约时段有误/}).click()
    await expect(page).toHaveURL(/\/complaints\/182$/)
    await expect(page.getByText('已解决',{exact:true})).toBeVisible()
    await expect(page.getByText('处理结果：全额退款',{exact:true})).toBeVisible()
    await expect(page.getByText('处理说明：',{exact:true})).toHaveCount(0)
    await page.getByRole('button',{name:'我要申诉'}).click()
    const submit=page.getByRole('button',{name:'提交申诉'})
    await expect(submit).toBeDisabled()
    await page.getByLabel('申诉原因').fill('请核对周末的可用时间。')
    await expect(submit).toBeEnabled()
    await page.getByRole('link',{name:'查看投诉记录'}).click()
    await expect(page.getByText(ticket.content,{exact:true})).toBeVisible()
  })

  test('客户投诉：游客可独立阅读文字回复，不依赖处理结果码',async({page})=>{
    const resultReason='已收到时段变更记录，正在核对。'
    await reads(page,theme,{
      '/api/order/complaint/184':{role:'guest',data:{complaint:{id:184,orderId:384,type:'其他',status:'PROCESSING',content:'预约时段需要核对。',resultReason}}},
    },['guest','player'])
    await page.goto('/complaints/184')
    await expect(page.getByText('处理说明：'+resultReason,{exact:true})).toBeVisible()
    await expect(page.getByText('处理结果：',{exact:true})).toHaveCount(0)
  })

  test('客户投诉：历史结果用旧端中文，未识别的状态与结果保留原码',async({page})=>{
    const samples=[
      {id:185,status:'APPEAL_RESOLVED',statusText:'申诉处理完毕',result:'PARTIAL_REFUND',resultText:'部分退款'},
      {id:186,status:'RESOLVED',statusText:'已解决',result:'REJECT',resultText:'驳回投诉'},
      {id:187,status:'NEW_STAGE',statusText:'NEW_STAGE',result:'NEW_OUTCOME',resultText:'NEW_OUTCOME'},
    ]
    const tickets=samples.map(({id,status,result})=>({id,orderId:400+id,type:'其他',content:'本地工单 '+id,status,result}))
    const routes:Record<string,Read>={'/api/order/complaint/my':{role:'user',data:records(tickets)}}
    for(const ticket of tickets) routes['/api/order/complaint/'+ticket.id]={role:'user',data:{complaint:ticket}}
    await reads(page,theme,routes,['user'])
    await page.goto('/complaints')
    for(const {id,statusText,resultText} of samples) {
      const item=page.getByRole('link',{name:new RegExp('本地工单 '+id)})
      await expect(item.getByText(statusText,{exact:true})).toBeVisible()
      await item.click()
      await expect(page).toHaveURL(new RegExp('/complaints/'+id+'$'))
      await expect(page.getByText(statusText,{exact:true})).toBeVisible()
      await expect(page.getByText('处理结果：'+resultText,{exact:true})).toBeVisible()
      await page.getByRole('link',{name:'查看投诉记录'}).click()
    }
  })

  test('客户投诉：仅有打手身份时列表和详情都不读客户工单',async({page})=>{
    await reads(page,theme,{},['player'])
    for(const path of ['/complaints','/complaints/181']) {
      await page.goto(path)
      const login=page.getByRole('link',{name:'登录查看投诉'})
      await expect(login).toBeVisible()
      const target=new URL((await login.getAttribute('href'))!,page.url())
      expect(target.pathname).toBe('/login')
      expect(target.searchParams.get('redirect')).toBe(path)
    }
  })

  test('余额进入充值：流水与套餐来自不同接口；只选套餐不发起扣款',async({page},info)=>{
    await reads(page,'neumorphism',{
      '/api/user/wallet':{role:'user',data:{balance:'199.05'}},
      '/api/pay/transactions':{role:'user',data:records([{id:4,type:'REFUND',amount:'12.20'}])},
      '/api/system/recharge-packages':{data:[{id:'s',name:'周末小队训练补给套餐',amount:30,bonus:2}]},
      '/api/system/config/site':{data:{wx_pay_enabled:'true',wx_pay_official_enabled:'true'}},
    },['user','player'])
    await page.goto('/wallet')
    await expect(page.getByText('¥199.05',{exact:true})).toBeVisible()
    await expect(page.getByText('+¥12.20',{exact:true})).toBeVisible()
    const recharge=page.getByRole('link',{name:'充值',exact:true})
    await inspectView(page,'wallet',recharge,info,'neumorphism')
    await recharge.click()
    const pay=page.getByRole('button',{name:'立即微信充值'}), option=page.getByRole('radio',{name:/周末小队训练补给套餐/})
    await expect(pay).toBeDisabled()
    await option.check()
    await expect(option).toBeChecked()
    await inspectView(page,'wallet-recharge',pay,info,'neumorphism')
    await page.getByRole('link',{name:'查看余额与流水'}).click()
    await expect(page.getByText('¥199.05',{exact:true})).toBeVisible()
  })

  test('打手提现：列表进详情，保留金额、审核状态和脱敏尾号',async({page},info)=>{
    await reads(page,theme,{
      '/api/player/withdraw':{role:'player',data:records([{id:17,status:'PENDING',amount:'27.80'}])},
      '/api/player/withdraw/17':{role:'player',data:{id:17,status:'PENDING',amount:'27.80',accountType:'BANK',accountNoSnapshot:'fixture-account-1234'}},
    },['user','player'])
    await page.goto('/work/player/withdraw/history')
    const item=page.getByRole('link',{name:/27\.80/})
    await inspectView(page,'player-withdraw-list',item,info,theme)
    await item.click()
    await expect(page.getByRole('heading',{name:'审核中'})).toBeVisible()
    await expect(page.getByText('尾号 1234',{exact:true})).toBeVisible()
    await expect(page.getByRole('main')).not.toContainText('fixture-account')
    const back=page.getByRole('button',{name:'返回',exact:true})
    await inspectView(page,'player-withdraw-detail',back,info,theme)
    await back.click()
    await expect(item).toBeVisible()
  })

  test('维护页：点击检查后原位显示未恢复，而不是空页或首页',async({page},info)=>{
    await reads(page,theme,{'/api/system/maintenance/status':{data:{suspended:true,updating:false}}})
    await page.goto('/maintenance')
    const retry=page.getByRole('button',{name:'检查是否恢复'})
    await retry.click()
    await expect(page.getByRole('main').getByRole('status')).toHaveText('服务暂未恢复')
    await inspectView(page,'maintenance',retry,info,theme)
    await expect(page).toHaveURL(/\/maintenance$/)
  })
})
