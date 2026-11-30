import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect,type Route } from '@playwright/test'
import { fixtureApi,test } from './apiFixture'

const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
const url=(r:Route)=>new URL(r.request().url())
const product={id:41,name:'双人护航',price:35,salesCount:23,perUserLimitType:2,serviceContent:'使用指定地图',detail:'<p>开始前确认角色</p>'}

test('520 首页搜索把关键词传到商品列表并显示搜索结果',async({page})=>{
  await fixtureApi(page,r=>{
    const u=url(r)
    const site={site_name:'520 店铺'}
    if(u.pathname==='/api/public/bootstrap')return ok(r,homeBootstrap({site}))
    if(u.pathname.endsWith('/config/site'))return ok(r,site)
    if(u.pathname.endsWith('/product/list')){
      expect(u.searchParams.get('keyword')).toBe('护航')
      return ok(r,{records:[product],pages:1})
    }
    return ok(r,[])
  })
  await page.goto('/')
  await page.getByRole('searchbox',{name:'搜索你需要的服务'}).fill('护航')
  await page.getByRole('button',{name:'搜索',exact:true}).click()
  await expect(page).toHaveURL(/\/catalog\?q=/)
  await expect(page.getByRole('region',{name:'商品列表'}).getByRole('link',{name:/双人护航/})).toBeVisible()
})

test('我的：客户余额走私有接口，订单标签和评价从首页可达',async({page})=>{
  await page.addInitScript(()=>{
    localStorage.setItem('delta-h5:session:'+location.host+':user','test-customer')
    localStorage.setItem('delta-h5:session:'+location.host+':player','not-a-customer')
  })
  await fixtureApi(page,r=>{
    const u=url(r)
    const auth=()=>expect(r.request().headers().authorization).toBe('Bearer test-customer')
    if(u.pathname.endsWith('/user/profile')){auth();return ok(r,{id:23,nickname:'验收用户'})}
    if(u.pathname.endsWith('/user/wallet')){auth();return ok(r,{balance:'12.50'})}
    if(u.pathname.endsWith('/order/my')){
      auth()
      if(u.searchParams.get('status')==='PENDING_PAYMENT')
        return ok(r,{records:[{id:1,userId:23,productName:'待付护航',status:'PENDING_PAYMENT',amount:18}],pages:1})
      return ok(r,{records:[{id:2,userId:23,playerId:87,productName:'完成护航',status:'CONFIRMED',amount:22},{id:3,productName:'活跃护航',status:'IN_PROGRESS'},{id:9,userId:44,productName:'绑定的游客历史',status:'CONFIRMED'}],pages:1})
    }
    return ok(r,{})
  })
  await page.goto('/account')
  await expect(page.getByText('验收用户')).toBeVisible()
  await expect(page.getByText('¥12.50')).toBeVisible()
  await expect(page.getByRole('link',{name:'充值'})).toHaveAttribute('href','/wallet/recharge')
  await expect(page.getByRole('link',{name:'我的收藏'})).toHaveAttribute('href','/account/library')
  await expect(page.getByRole('link',{name:'优惠券'})).toHaveAttribute('href','/account/coupons')
  await page.getByRole('link',{name:'待支付'}).click()
  await expect(page.getByText('待付护航')).toBeVisible()
  await expect(page.getByRole('link',{name:'去支付'})).toHaveAttribute('href','/orders/1/pay')
  await page.getByRole('navigation',{name:'订单状态'}).getByRole('link',{name:'已完成'}).click()
  await expect(page.getByText('完成护航')).toBeVisible()
  await expect(page.getByText('活跃护航')).toHaveCount(0)
  await expect(page.getByRole('link',{name:'去评价'})).toHaveAttribute('href','/reviews/new?orderId=2')
  await expect(page.getByRole('link',{name:'再次下单'})).toHaveAttribute('href','/checkout/repeat/2')
  await expect(page.getByRole('link',{name:'聊天'})).toHaveAttribute('href','/messages/by-order/2')
  await expect(page.getByText('绑定的游客历史')).toBeVisible()
  await expect(page.locator('a[href="/checkout/repeat/9"]')).toHaveCount(0)
})

test('打手搜索和等级使用服务端过滤，返回后不串列表',async({page})=>{
  await fixtureApi(page,r=>{
    const u=url(r)
    if(u.pathname.endsWith('/app/players/categories'))return ok(r,[{id:3,name:'金牌'}])
    if(u.pathname.endsWith('/app/players')){
      if(u.searchParams.get('level')==='3' && u.searchParams.get('keyword')==='队长')
        return ok(r,{records:[{id:9,nickname:'在线队长',isOnline:1},{id:10,nickname:'离线队长',isOnline:0}],pages:1})
      return ok(r,{records:[{id:2,nickname:'默认打手',isOnline:1}],pages:1})
    }
    return ok(r,{})
  })
  await page.goto('/players')
  await expect(page.getByText('默认打手')).toBeVisible()
  await page.getByRole('button',{name:'搜索打手',exact:true}).click()
  await page.getByRole('searchbox',{name:'搜索打手昵称'}).fill('队长')
  await page.getByLabel('打手等级').selectOption('3')
  await expect(page.getByText('在线队长')).toBeVisible()
  await expect(page.getByText('离线队长')).toBeVisible()
  await page.getByRole('checkbox',{name:'仅在线'}).check()
  await expect(page.getByText('离线队长')).toHaveCount(0)
  await page.goBack()
  await expect(page.getByText('默认打手')).toBeVisible()
  await expect(page.getByText('在线队长')).toHaveCount(0)
})

test('商品详情显示独立说明、分类和销量；暂停直购后只能去客服',async({page})=>{
  await fixtureApi(page,r=>{
    const u=url(r)
    if(u.pathname.endsWith('/app/product/41'))return ok(r,{product,categoryName:'护航服务'})
    if(u.pathname.endsWith('/config/site'))return ok(r,{order_purchase_enabled:'false',order_contact_purchase_enabled:'true'})
    return ok(r,{records:[],pages:1})
  })
  await page.goto('/products/41')
  const info=page.getByRole('region',{name:'服务信息'})
  await expect(info.getByText('护航服务',{exact:true})).toBeVisible()
  await expect(info.getByText('23 单')).toBeVisible()
  await expect(info.getByText('每 7 天限购一次')).toBeVisible()
  await expect(info.getByText('使用指定地图')).toBeVisible()
  await expect(page.getByText('开始前确认角色')).toBeVisible()
  const actions=page.getByRole('region',{name:'购买操作'})
  await expect(page.getByRole('banner').getByRole('link',{name:'收藏商品'})).toHaveAttribute('href','/login?redirect=/products/41')
  await expect(actions.getByRole('button',{name:'购物车'})).toBeVisible()
  await expect(actions.getByRole('link',{name:'联系客服购买'})).toBeInViewport()
  await expect(actions.getByRole('link',{name:'立即购买'})).toHaveCount(0)
  await actions.getByRole('link',{name:'联系客服购买'}).click()
  await expect(page).toHaveURL(/\/login\?redirect=\/products\/41$/)
})
