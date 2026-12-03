import { expect,type Page,type Route } from '@playwright/test'
import { test,fixtureApi } from './apiFixture'

test.use({ viewport:{width:390,height:844} })

const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
const prizes=[
  {id:1,name:'陪练体验券',type:'COUPON'},
  {id:2,name:'俱乐部徽章',type:'PHYSICAL'},
  {id:3,name:'谢谢参与',type:'NONE'},
]
const receipt={recordId:700,prizeId:1,prizeName:prizes[0]!.name,type:'COUPON',status:'FULFILLED'}
async function fixture(page:Page,{theme='default',loss='',failRecheck=false}:{theme?:string;loss?:'none'|'applied'|'';failRecheck?:boolean}={}){
  const state={posts:0,reads:0,records:[] as (string|null)[],result:null as typeof receipt | null}
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','wheel-fixture'))
  await fixtureApi(page,r=>{
    const req=r.request(),u=new URL(req.url()),p=u.pathname
    if(p==='/api/order/31')return ok(r,{id:31,orderNo:'demo-31',productName:'训练订单',status:'PAID',amount:'25.00'})
    if(p.startsWith('/api/user/lucky-wheel/'))expect(req.headers().authorization).toBe('Bearer wheel-fixture')
    if(p==='/api/user/lucky-wheel/orders/31'){
      state.reads++
      if(failRecheck && state.reads===2)return r.abort('failed')
      return ok(r,{activityId:71,activityName:'订单幸运转盘',rules:'每个符合条件的订单最多抽奖一次。',availableChances:state.result?0:1,prizes,result:state.result})
    }
    if(p==='/api/user/lucky-wheel/orders/31/draw'){
      expect(req.method()).toBe('POST');expect(req.postData()).toBeNull();state.posts++
      if(loss && state.posts===1){
        if(loss==='applied')state.result=receipt
        return r.abort('failed')
      }
      state.result=receipt;return ok(r,receipt)
    }
    if(p==='/api/user/lucky-wheel/records'){
      const id=u.searchParams.get('beforeId')
      expect(u.searchParams.get('size')).toBe('30');state.records.push(id)
      if(id)return ok(r,[{...receipt,recordId:670,prizeName:'徽章',type:'PHYSICAL',status:'PENDING',orderId:31}])
      return ok(r,Array.from({length:30},(_,i)=>({...receipt,recordId:700-i,orderId:31,activityId:71,createdAt:'2026-12-03T12:00:00'})))
    }
    if(p==='/api/system/config/site')return ok(r,{age_confirmation_enabled:'false'})
    return ok(r,[])
  })
  await page.route('**/api/system/config/theme',r=>ok(r,{id:theme,userSwitchEnabled:'false'}))
  return state
}
for(const [theme,reduce] of [['default',false],['dark',true],['neumorphism',false]] as const)
  test('390px 支付结果与转盘：'+theme+'，减少动效='+reduce,async({page})=>{
    await page.emulateMedia({reducedMotion:reduce?'reduce':'no-preference'})
    const state=await fixture(page,{theme})
    await page.goto('/orders/31/pay')
    await expect(page.locator('html')).toHaveAttribute('data-theme',theme)
    await expect(page.getByText('支付成功')).toBeVisible()
    await page.getByRole('button',{name:'去抽奖'}).click()
    const dlg=page.getByRole('dialog',{name:'订单幸运转盘'})
    await expect(dlg).toBeVisible()
    await expect(dlg.getByText('可用机会：1 次')).toBeVisible()
    const draw=dlg.getByRole('button',{name:'立即抽奖'})
    // Measure the layout box, not a visually scaled frame during dialog entry.
    expect(await draw.evaluate(el=>Math.min(el.offsetWidth,el.offsetHeight))).toBeGreaterThanOrEqual(44)
    const face=dlg.locator('.wheel-face')
    await draw.click()
    if(reduce)await expect(face).toHaveCSS('transition-duration','0s')
    else await expect(face).toHaveClass(/wheel-spinning/)
    await expect(dlg.getByRole('status').filter({hasText:'优惠券已发放'})).toContainText('陪练体验券')
    await expect(face).toHaveAttribute('style',reduce?/rotate\(300deg\)/:/rotate\(1380deg\)/)
    expect(state.posts).toBe(1)
    expect(state.reads).toBe(1)
    expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1)).toBe(true)
    await dlg.getByRole('link',{name:'我的中奖记录'}).click()
    await expect(page).toHaveURL(/\/account\/lucky-wheel-records$/)
    await expect(page.getByRole('listitem').filter({hasText:'优惠券已发放'})).toHaveCount(30)
    await page.getByRole('button',{name:'加载更多'}).click()
    await expect(page.getByText('待核销')).toBeVisible()
    expect(state.records).toEqual([null,'671'])
  })

for(const loss of ['none','applied'] as const)
  test('提交应答丢失：'+loss+'，仅核对或按同一订单重试',async({page})=>{
    const state=await fixture(page,{loss})
    await page.goto('/orders/31')
    await page.getByRole('button',{name:'去抽奖'}).click()
    const dlg=page.getByRole('dialog',{name:'订单幸运转盘'})
    await dlg.getByRole('button',{name:'立即抽奖'}).click()
    if(loss==='none'){
      await expect(dlg.getByRole('alert')).toContainText('结果暂未确认')
      expect(state.posts).toBe(1)
      await dlg.getByRole('button',{name:'重试本次抽奖'}).click()
    }
    await expect(dlg.getByText('优惠券已发放')).toBeVisible()
    expect(state.posts).toBe(loss==='none'?2:1)
    await dlg.getByRole('button',{name:'关闭转盘'}).click()
    await page.reload()
    await page.getByRole('button',{name:'查看抽奖结果'}).click()
    await expect(dlg.getByText('优惠券已发放')).toBeVisible()
    await expect(dlg.getByRole('button',{name:'立即抽奖'})).toHaveCount(0)
  })

test('抽奖应答和首次核对均断线：保留可操作的核对入口，不再提交',async({page})=>{
  const state=await fixture(page,{loss:'applied',failRecheck:true})
  await page.goto('/orders/31')
  const dialog=page.getByRole('dialog',{name:'订单幸运转盘'})
  await page.getByRole('button',{name:'去抽奖'}).click()
  await dialog.getByRole('button',{name:'立即抽奖'}).click()
  await expect(page.getByRole('dialog')).toContainText('请先重新核对本单抽奖资格')
  const recheck=page.getByRole('dialog').getByRole('button',{name:'重新核对抽奖资格'})
  await expect(page.getByRole('dialog').getByRole('button',{name:/立即抽奖|重试本次抽奖/})).toHaveCount(0)
  expect(state.posts).toBe(1)
  await recheck.click()
  await expect(dialog.getByText('优惠券已发放')).toBeVisible()
  expect(state.reads).toBe(3)
  expect(state.posts).toBe(1)
})
