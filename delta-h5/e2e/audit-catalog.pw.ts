import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect,type Page } from '@playwright/test'
import { fileURLToPath } from 'node:url'
import { test } from './apiFixture'

// Only public reads. Use the Java response envelopes/field names, never replacement page HTML.
type Replies = Record<string,unknown | ((u:URL)=>unknown)>
const rows=(records:unknown[])=>({records,pages:1})
const site='/api/system/config/site', tree='/api/product/category/tree'
const publicSite={order_purchase_enabled:'true',player_directory_enabled:'true'}
const pictures=fileURLToPath(new URL('./fixtures/covers/escort.webp',import.meta.url))
const publicPlayer={id:47,nickname:'阶段训练导师',levelName:'进阶',gameLevel:'巅峰段位',skillTags:'["拆解复盘","指挥"]',
  serviceTypes:'双人训练，赛后分析',avgRating:4.8,orderCount:0,completeRate:96,isOnline:1,canOrder:true,
  coverImage:'/file/audit-cover.webp',albumImages:['/file/audit-first.webp','/file/audit-second.webp']}
async function mock(page:Page,overrides:Replies={}){
  const reads:URL[]=[]
  const data:Replies={
    [site]:publicSite,
    '/api/system/config/theme':{id:'default',userSwitchEnabled:'false'},
    [tree]:[], '/api/product/recommend/categories':[],
    '/api/product/flash-sale/home':{serverNow:Date.now(),items:[]},
    '/api/system/notice/active':[], '/api/app/display/purchase-feed':{enabled:false,items:[]},
    '/api/app/players/categories':[{id:3,name:'进阶组'}], '/api/app/players/layout':{licensed:true,layout:'compact'},
    '/api/app/players':rows([publicPlayer]), '/api/app/players/47':publicPlayer, '/api/app/players/47/reviews':rows([]),
    '/api/app/product/23':{product:{id:23,name:'组队训练',price:999},categoryName:'陪练'},
    '/api/app/product/23/skus':{required:false,items:[]}, '/api/product/flash-sale/active':{active:false},
    '/api/order/review/product/23':rows([]),...overrides,
  }
  await page.route('**/file/audit-*.webp',r=>r.fulfill({path:pictures,contentType:'image/webp'}))
  await page.route('**/api/**',async r=>{
    const u=new URL(r.request().url())
    if(u.pathname===site && u.searchParams.get('view')==='age-confirmation')return r.fallback()
    expect(r.request().method(),u.pathname).toBe('GET')
    expect(r.request().headers().authorization,u.pathname).toBeUndefined()
    expect(Object.hasOwn(data,u.pathname),'Unexpected endpoint: '+u.pathname).toBe(true)
    reads.push(u)
    const result=data[u.pathname]
    return r.fulfill({json:{code:200,data:typeof result==='function'?result(u):result}})
  })
  return reads
}
test('后台放大图片：未设置目标时点击可查看原图，商品跳转仍指向详情',async({page})=>{
  await mock(page,{'/api/public/bootstrap':homeBootstrap({site:publicSite,banners:[
    {id:1,imageUrl:'/file/audit-cover.webp',title:'夏季训练营',linkType:'none',linkValue:''},
    {id:2,imageUrl:'/file/audit-first.webp',title:'限定训练',linkType:'product',linkValue:'23'},
  ]})})
  await page.goto('/')
  await expect(page.getByRole('link',{name:'限定训练'})).toHaveAttribute('href','/products/23')
  const open=page.getByRole('button',{name:'放大夏季训练营'})
  await open.click({timeout:3500})
  const dialog=page.getByRole('dialog',{name:'活动图片预览'})
  await expect(dialog.getByRole('img')).toHaveAttribute('src','/file/audit-cover.webp')
  await dialog.getByRole('button',{name:'关闭预览'}).click()
  await expect(open).toBeFocused()
  await expect(page).toHaveURL(/\/$/)
})
test('已生效横幅不能因顺位排在第九而丢失',async({page})=>{
  await mock(page,{'/api/public/bootstrap':homeBootstrap({site:publicSite,banners:Array.from({length:9},(_,i)=>({
    id:i+1,title:'活动 '+(i+1),imageUrl:'/file/audit-'+i+'.webp',linkType:'product',linkValue:String(i+1),
  }))})})
  await page.goto('/')
  await expect(page.getByRole('link',{name:'活动 9',exact:true})).toHaveAttribute('href','/products/9')
})
test('首页一级分类包含子类商品；子分类、无子类入口按实际分类筛选',async({page})=>{
  const categories=[{id:11,name:'综合训练',children:[{id:21,name:'双人训练'}]},{id:31,name:'单项指导',children:[]}]
  const reads=await mock(page,{[tree]:categories,'/api/public/bootstrap':homeBootstrap({site:publicSite,
    categories:categories.map(({id,name,children})=>({id,name,hasChildren:children.length>0})),
  }),
    '/api/product/list':(u:URL)=>rows(u.searchParams.get('categoryId')==='21'||(!u.searchParams.has('categoryId')&&u.searchParams.get('parentCategoryId')==='11')
      ?[{id:23,name:'子类商品',price:9}]:[]),
  })
  await page.goto('/')
  await expect(page.getByRole('link',{name:'单项指导',exact:true})).toHaveAttribute('href','/catalog?category=31')
  expect(reads.filter(u=>u.pathname==='/api/public/bootstrap')).toHaveLength(1)
  expect(reads.map(u=>u.pathname)).not.toContain(site)
  expect(reads.map(u=>u.pathname)).not.toContain(tree)
  await page.getByRole('link',{name:'综合训练',exact:true}).click()
  await expect(page.getByRole('link',{name:/子类商品/})).toBeVisible()
  expect(reads.map(u=>u.pathname)).toContain(tree)
  expect(reads.filter(u=>u.pathname==='/api/public/bootstrap')).toHaveLength(1)
  const requests=()=>reads.filter(x=>x.pathname==='/api/product/list')
  expect(requests().at(-1)!.searchParams.get('parentCategoryId')).toBe('11')
  expect(requests().at(-1)!.searchParams.has('categoryId')).toBe(false)
  await page.getByRole('link',{name:'双人训练',exact:true}).click()
  await expect.poll(()=>requests().at(-1)?.searchParams.get('categoryId')).toBe('21')
  await expect(page.getByRole('link',{name:/子类商品/})).toBeVisible()
})
test('详情没有列表汇总字段时，起价只取可售 SKU；选中后仅携带 SKU 进入购买',async({page})=>{
  const reads=await mock(page,{'/api/app/product/23/skus':{required:true,items:[
    {id:80,name:'已售罄',price:1,stock:0},{id:81,name:'双人',price:29.9,stock:2},{id:82,name:'单人',price:15.5,stock:4},
  ]}})
  await page.goto('/products/23')
  await expect(page.getByText('¥15.50 起',{exact:true})).toBeVisible()
  const select=page.getByLabel('选择规格')
  await expect(select.locator('option[value="80"]')).toBeDisabled()
  await expect(page.getByRole('link',{name:'立即购买'})).toHaveCount(0)
  await select.selectOption('81')
  await expect(page.getByRole('region',{name:'商品概览'}).getByText('¥29.90',{exact:true})).toBeVisible()
  await page.getByRole('link',{name:'立即购买'}).click()
  await expect(page).toHaveURL(/\/checkout\/23\?sku=81$/)
  await expect(page.getByRole('link',{name:'登录后下单'})).toBeVisible()
  expect(reads.some(x=>x.pathname.endsWith('/quote'))).toBe(false)
})
test('发布的规格全部缺货时不显示虚假起价，不提示选择不可用规格',async({page})=>{
  await mock(page,{'/api/app/product/23/skus':{required:true,items:[{id:80,name:'售罄',price:2,stock:0}]}})
  await page.goto('/products/23')
  await expect(page.getByText('当前没有可售规格')).toBeVisible()
  await expect(page.getByRole('button',{name:'暂无可售规格'})).toBeDisabled()
  await expect(page.getByRole('link',{name:'立即购买'})).toHaveCount(0)
  await expect(page.getByText(/¥999|¥2.00 起/)).toHaveCount(0)
})
test('公共打手：目录到主页保留服务类型、技能与业务统计；真实零值不被当作缺失',async({page})=>{
  const reads=await mock(page)
  await page.goto('/players')
  await expect(page.locator('.roster')).toHaveAttribute('data-layout','compact')
  await page.getByRole('button',{name:'进阶组'}).click()
  await expect.poll(()=>reads.filter(x=>x.pathname==='/api/app/players').at(-1)?.searchParams.get('level')).toBe('3')
  await page.getByRole('link',{name:/阶段训练导师/}).click()
  const main=page.getByRole('main')
  await expect(main.getByRole('heading',{name:'阶段训练导师'})).toBeVisible()
  for(const field of ['巅峰段位','拆解复盘','双人训练','赛后分析','96%','4.8'])
    await expect(main).toContainText(field)
  await expect(main.getByText('累计接单',{exact:true}).locator('..')).toContainText('0')
  await expect(page.getByRole('link',{name:'指定此打手购买'})).toHaveAttribute('href','/players/47?book=1')
})
test('打手相册打开所选原图；切换图片、退出不跳离主页',async({page})=>{
  await mock(page)
  await page.goto('/players/47')
  const open=page.getByRole('button',{name:'预览打手相册第 2 张'})
  await open.click({timeout:3500})
  const dialog=page.getByRole('dialog',{name:'打手相册预览'})
  await expect(dialog.getByRole('img')).toHaveAttribute('src','/file/audit-second.webp')
  await dialog.getByRole('button',{name:'上一张'}).click()
  await expect(dialog.getByRole('img')).toHaveAttribute('src','/file/audit-first.webp')
  await page.keyboard.press('Escape')
  await expect(dialog).toBeHidden()
  await expect(open).toBeFocused()
  await expect(page).toHaveURL(/\/players\/47$/)
})

test('打手主页仅联系客服购买：外部、站内和完全暂停三种配置不串入口',async({page})=>{
  const settings={player_directory_enabled:'true',order_purchase_enabled:'false',order_contact_purchase_enabled:'true',
    customer_service_mode:'external',customer_service_external_url:'https://help.example.invalid/support'}
  await mock(page,{[site]:()=>settings})
  await page.goto('/players/47')
  const contact=page.getByRole('link',{name:'联系客服购买',exact:true})
  await expect(contact).toHaveAttribute('href',settings.customer_service_external_url)
  await expect(page.getByRole('link',{name:'指定此打手购买'})).toHaveCount(0)
  settings.customer_service_mode='internal'
  await page.reload()
  await expect(contact).toHaveAttribute('href',/\/login\?redirect=.*players.*47/)
  // Contacting the player and opening the store customer service are distinct actions.
  await expect(page.getByRole('link',{name:'登录后联系打手'})).toBeVisible()
  settings.order_contact_purchase_enabled='false'
  await page.reload()
  await expect(page.getByRole('heading',{name:'阶段训练导师'})).toBeVisible()
  await expect(contact).toHaveCount(0)
  await expect(page.getByRole('link',{name:'指定此打手购买'})).toHaveCount(0)
})
test('目录布局首次读取失败时按后台和旧端的默认图文卡片展示',async({page})=>{
  await mock(page)
  await page.route('**/api/app/players/layout',r=>r.fulfill({status:503,json:{code:503,msg:'测试：配置暂不可读'}}))
  await page.goto('/players')
  await expect(page.getByRole('link',{name:/阶段训练导师/})).toBeVisible()
  await expect(page.locator('.roster')).toHaveAttribute('data-layout','grid')
})
test('打手的公开评价保留 Java 返回的商品名称，缺失的记录不借用上一条',async({page})=>{
  await mock(page,{'/api/app/players/47/reviews':rows([{id:1,content:'节奏很好',rating:5,productName:'专项复盘课'},
    {id:2,content:'沟通清楚',rating:4}])})
  await page.goto('/players/47')
  const review=page.getByRole('region',{name:'服务评价'}).getByRole('article')
  await expect(review.filter({hasText:'节奏很好'})).toContainText('专项复盘课')
  await expect(review.filter({hasText:'沟通清楚'})).not.toContainText('专项复盘课')
})
test('已开放的打手目录：第二页读取失败不清空第一页，重试不跳页、不重复',async({page})=>{
  await mock(page)
  const pages:number[]=[]
  await page.route('**/api/app/players?**',async r=>{
    const current=Number(new URL(r.request().url()).searchParams.get('pageNum'))
    pages.push(current)
    expect(r.request().method()).toBe('GET')
    expect(r.request().headers().authorization).toBeUndefined()
    if(current===2 && pages.filter(n=>n===2).length===1)
      return r.fulfill({status:503,json:{code:503,msg:'目录第二页暂不可用'}})
    const records=current===1?Array.from({length:12},(_,i)=>({id:i+1,nickname:'目录成员 '+(i+1)})):[{id:13,nickname:'目录成员 13'}]
    return r.fulfill({json:{code:200,data:{pages:2,records}}})
  })
  await page.goto('/players')
  const first=page.getByRole('link',{name:'目录成员 1 认证打手',exact:true})
  await expect(first).toBeVisible()
  await page.evaluate(()=>scrollTo(0,document.documentElement.scrollHeight))
  const alert=page.getByRole('alert').filter({hasText:'目录第二页暂不可用'})
  await expect(alert).toBeVisible()
  await expect(first).toBeAttached()
  await alert.getByRole('button',{name:'重试'}).click()
  await expect(page.getByRole('link',{name:'目录成员 13 认证打手',exact:true})).toBeVisible()
  expect(pages).toEqual([1,2,2])
  await expect(first).toHaveCount(1)
})
