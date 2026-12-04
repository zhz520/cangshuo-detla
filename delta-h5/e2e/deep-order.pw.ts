import { expect, type Page, type TestInfo } from '@playwright/test'
import { mkdir, writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import { test } from './apiFixture'

type Actor='user'|'guest'|'player'|'anonymous'
const sample={id:51,userId:7,productId:4,productName:'周末双排 · 战术训练',orderNo:'DEMO-051',
  amount:'86.50',baseAmount:'100.00',memberTier:'银卡',memberDiscountAmount:'10.00',couponDiscountAmount:'3.50',
  couponName:'训练券',status:'IN_PROGRESS',specInfo:'双排 / 晚间',extraFields:'{"战区":"北区"}'}
const cases=(records:unknown[])=>({records,pages:1})
async function readOnly(page:Page,role:Actor,table:Record<string,unknown>,width:number){
  await page.setViewportSize({width,height:740})
  await page.addInitScript(role=>{
    if(role!=='anonymous')(role==='guest'?sessionStorage:localStorage).setItem('delta-h5:session:'+location.host+':'+role,'deep-test-'+role)
  },role)
  const requests:string[]=[]
  await page.route('**/api/**',async r=>{
    const req=r.request(),url=new URL(req.url()),path=url.pathname.slice(4)
    if(path==='/system/config/site'&&url.searchParams.get('view')==='age-confirmation')return r.fallback()
    expect(req.method(),path).toBe('GET')
    const defaults:Record<string,unknown>={
      '/system/config/theme':{id:width===320?'default':'dark'}, '/system/config/site':{},
      '/workbench/summary':{systemUnread:0,chatUnread:0},
      '/user/lucky-wheel/orders/51':{activityId:null,activityName:'',availableChances:0,prizes:[]},
    }
    const data=Object.hasOwn(table,path)?table[path]:defaults[path]
    expect(data!==undefined,path).toBe(true)
    if(path.startsWith('/order/')||path==='/user/wallet'||path==='/user/profile'||path==='/player/profile'){
      expect(req.headers().authorization==='Bearer deep-test-'+role,path).toBe(true)
    }
    requests.push(path)
    await r.fulfill({json:{code:200,data}})
  })
  return requests
}
async function capture(page:Page,info:TestInfo,name:string){
  await expect.poll(()=>page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1)).toBe(true)
  const width=page.viewportSize()!.width
  const bytes=await page.screenshot({fullPage:true,animations:'disabled'})
  await info.attach(name,{body:bytes,contentType:'image/png'})
  const out=process.env.DELTA_VISUAL_DIR
  if(out){const dir=join(out,'deep-order',String(width));await mkdir(dir,{recursive:true});await writeFile(join(dir,name+'.png'),bytes)}
}
for(const width of [320,390]){
  test.describe('订单分组与可操作状态 · '+width,()=>{
    test('金额和主操作先于可折叠资料；折叠不重读，退款在审核时不能再次申请',async({page},info)=>{
      const calls=await readOnly(page,'user',{
        '/user/profile':{id:7},'/order/my':cases([sample]),'/order/51':sample,
        '/order/51/refunds':[{id:16,status:'CS_REVIEWED',amount:8.5,reason:'提前结束',updatedAt:'2026-10-01 13:05'}],
        '/order/51/progress':[{id:8,type:'PROGRESS',content:'已完成第一节',createdAt:'2026-10-01 13:00'}],
      },width)
      await page.goto('/orders')
      await page.getByRole('link',{name:/周末双排.*DEMO-051/}).click()
      const summary=page.getByRole('article',{name:'订单摘要'})
      await expect(summary).toContainText('¥86.50')
      const action=page.getByRole('region',{name:'订单操作'}),toggle=page.locator('summary').filter({hasText:'订单资料'})
      expect((await action.boundingBox())!.y).toBeLessThan((await toggle.boundingBox())!.y)
      const section=page.getByRole('list',{name:'退款申请记录'})
      await expect(section).toContainText('待审批决定 · ¥8.50')
      await expect(page.getByRole('button',{name:'申请退款',exact:true})).toHaveCount(0)
      await expect(page.getByRole('list',{name:'服务进度记录'})).toContainText('已完成第一节')
      const before=calls.length
      await toggle.focus();await toggle.press('Enter')
      await expect(page.getByText('订单号：DEMO-051')).toBeHidden()
      await toggle.press('Space')
      await expect(page.getByText('订单号：DEMO-051')).toBeVisible()
      expect(calls.length).toBe(before)
      await capture(page,info,'order-refund-history')
    })
    test('支付确认可以取消；独立金额区和确认区金额一致，不触发付款',async({page},info)=>{
      const calls=await readOnly(page,'user',{'/order/51':{...sample,status:'PENDING_PAYMENT'},'/user/wallet':{balance:90},'/system/config/site':{wx_pay_enabled:'false'}},width)
      await page.goto('/orders/51/pay')
      await expect(page.getByRole('heading',{name:'¥86.50'})).toBeVisible()
      const balance=page.getByRole('button',{name:/余额支付 ·/})
      await balance.click()
      const panel=page.getByRole('dialog',{name:'余额支付确认'})
      await expect(panel).toContainText('确认从余额支付 ¥86.50')
      await expect(panel.getByRole('button',{name:'取消'})).toBeFocused()
      const lines=await panel.getByRole('button',{name:'确认余额支付'}).evaluate(el=>{
        const range=document.createRange();range.selectNodeContents(el)
        return new Set(Array.from(range.getClientRects(),r=>Math.round(r.top))).size
      })
      expect(lines,'默认字号的小屏确认动作不能把最后一个字孤立换行').toBe(1)
      await capture(page,info,'payment-confirm')
      await page.keyboard.press('Escape')
      await expect(panel).toHaveCount(0);await expect(balance).toBeFocused()
      expect(calls.filter(p=>p==='/order/51')).toHaveLength(1)
    })
    test('下单与复购采用新报价：表头和提交区一致，草稿改动无创建请求',async({page},info)=>{
      await readOnly(page,'user',{
        '/system/config/site':{order_purchase_enabled:'true'},'/product/4':{categoryId:2},
        '/app/product/4/skus':{required:false,items:[]},'/product/category/2/form-fields':[{id:8,fieldType:'TEXT',fieldLabel:'区服',required:1}],
        '/user/game-info/list/2':[], '/user/coupons/mine':[], '/app/players/categories':[],
        '/order/quote':{...sample,productId:4},'/order/51':{...sample,status:'REVIEWED',amount:1,extraFields:'{"区服":"一区"}'},
      },width)
      for(const path of ['/checkout/4','/checkout/repeat/51']){
        await page.goto(path)
        const total=page.getByRole('region',{name:'订单报价'})
        await expect(total).toContainText('应付金额 ¥86.50')
        await expect(page.locator('.checkout-submit')).toContainText('本次应付 ¥86.50')
        await expect(total).toContainText('优惠券减免')
        const field=page.getByLabel('区服（必填）')
        if(path.includes('repeat'))await expect(field).toHaveValue('一区')
        await field.fill('二区')
        await expect(page.getByRole('button',{name:'提交订单'})).toBeEnabled()
      }
      await capture(page,info,'repeat-checkout')
    })
    test('游客投诉按处理与申诉分组；新建投诉保留草稿和必填状态',async({page},info)=>{
      const record={id:42,orderId:51,type:'服务质量',status:'APPEAL_RESOLVED',content:'实际时长不足',result:'PARTIAL_REFUND',refundAmount:8.5,
        resultReason:'已按服务时长处理。',appealResult:'维持原处理',appealReason:'请求核对开始时间。',appealResolvedAt:'2026-10-01 16:00'}
      await readOnly(page,'guest',{'/order/complaint/my':cases([record]),'/order/complaint/42':{complaint:record},'/order/51':sample},width)
      await page.goto('/complaints')
      await page.getByRole('link',{name:/服务质量.*实际时长不足/}).click()
      await expect(page.getByRole('region',{name:'客服处理'})).toContainText('退款金额：¥8.50')
      await expect(page.getByRole('region',{name:'申诉进展'})).toContainText('维持原处理')
      await expect(page.getByRole('button',{name:'我要申诉'})).toHaveCount(0)
      await capture(page,info,'complaint-resolution')
      await page.goto('/complaints/new?orderId=51')
      const submit=page.getByRole('button',{name:'提交投诉'})
      await expect(submit).toBeDisabled()
      await page.getByLabel('投诉内容').fill('请核对已提供的服务时长。')
      await page.getByLabel('期望处理方式').selectOption('重新服务')
      await expect(submit).toBeEnabled()
      await capture(page,info,'complaint-form')
    })
    test('游客查单不暴露查单码，错误角色不能进入客户评价表单',async({page},info)=>{
      const calls=await readOnly(page,'anonymous',{},width)
      await page.goto('/orders/lookup')
      const group=page.getByRole('group',{name:'查单凭证'})
      await expect(group.getByLabel('查单码')).toHaveAttribute('type','password')
      await expect(page.getByRole('button',{name:'查看游客订单'})).toBeDisabled()
      await capture(page,info,'lookup')
      await page.goto('/reviews/new?orderId=51')
      await expect(page.getByRole('link',{name:'登录后继续'})).toBeVisible()
      expect(calls.filter(p=>p.startsWith('/order/'))).toEqual([])
    })
    test('客户评价只在确认后可填写；选择评分不提交',async({page},info)=>{
      await readOnly(page,'user',{'/order/51':{...sample,status:'CONFIRMED'}},width)
      await page.goto('/reviews/new?orderId=51')
      const submit=page.getByRole('button',{name:'提交评价'})
      await expect(submit).toBeDisabled()
      await page.getByLabel('评分').selectOption('4')
      await page.getByLabel('评价内容').fill('沟通清楚，下次会再来。')
      await expect(submit).toBeEnabled()
      await capture(page,info,'customer-review')
    })
    test('打手收到的评价是只读卡片，回复与客户正文分层',async({page},info)=>{
      await readOnly(page,'player',{'/player/profile':{id:7},'/order/review/player/7':cases([{id:19,orderId:51,rating:4,content:'沟通清楚。',reply:'谢谢反馈。',createdAt:'2026-10-01 17:00'}])},width)
      await page.goto('/work/player/reviews')
      await expect(page.getByText('沟通清楚。')).toBeVisible()
      await expect(page.getByText('回复：谢谢反馈。')).toBeVisible()
      await expect(page.getByRole('button',{name:'提交评价'})).toHaveCount(0)
      await capture(page,info,'player-reviews')
    })
  })
}
