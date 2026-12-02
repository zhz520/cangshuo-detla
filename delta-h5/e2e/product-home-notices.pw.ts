import {homeBootstrap,type HomeFixture} from './fixtures/homeBootstrap'
import { expect,type Page,type TestInfo } from '@playwright/test'
import { fileURLToPath } from 'node:url'
import { fixtureApi,test } from './apiFixture'

const imagePath=fileURLToPath(new URL('./fixtures/covers/escort.webp',import.meta.url))
const photo='/file/home-fixture.webp'
const rich='<h1>一级标题</h1><h4>小标题</h4><p style="text-align:center"><span style="color:#3276ab;background-color:#f0f0ff;font-size:24px;font-style:italic;font-weight:700;text-decoration:underline;position:fixed">编辑器样式</span></p>'+
  '<ol><li>先预约</li></ol><ul><li>带好装备</li></ul><p><u>下划线</u><br><em>斜体</em><strong>强调</strong></p>'+
  '<a href="https://docs.example.invalid/help">详情说明</a><img alt="公告配图" src="'+photo+'"><aside data-note="ignored">附注</aside>'
const first={id:1,title:'服务调整',popupDisplay:1,createdAt:'2026-01-02',updatedAt:'r1',content:rich+'<p>服务时段安排</p>'.repeat(55)}
const second={id:2,title:'本周排期',popupDisplay:1,updatedAt:'r2',content:'<p>周六开放</p>'}
const extra={id:3,title:'报名须知',popupDisplay:0,updatedAt:'r3',content:'<p>请提前报名</p>'}
const banners=[
  {id:4,title:'冬季训练',subtitle:'三场连练',buttonText:'看服务',imageUrl:photo,linkType:'product',linkValue:'42'},
  {id:5,title:'春季训练',imageUrl:photo,linkType:'none'},
  {id:6,title:'训练手册',imageUrl:photo,linkType:'url',linkValue:'https://club.example.invalid/manual'},
]
const site={site_name:'本地训练营',customer_service_home_icon_visible:'false',notice_popup_every_visit:'false'}
const roots=[{id:8,name:'训练专区',hasChildren:false}]
const cards=[{id:42,name:'双人训练课',price:66}]
const home=(changes:HomeFixture={})=>homeBootstrap({site,banners,categories:roots,products:cards,...changes})
async function setup(page:Page,overrides:Record<string,unknown>={}){
  const invalid:string[]=[],queries:string[]=[]
  const response:Record<string,unknown>={
    '/public/bootstrap':home(),'/system/config/site':site,
    '/system/notice/active':[],'/product/category/tree':[{id:8,name:'训练专区',children:[]}],
    '/product/recommend/categories':[{id:4,name:'推荐分组'}],'/product/recommend':cards,
    '/product/flash-sale/home':{serverNow:Date.now(),items:[]},
    '/app/display/purchase-feed':{enabled:false,items:[]},'/product/list':{records:[{id:42,name:'双人训练课',price:66}],pages:1},
    ...overrides,
  }
  page.on('pageerror',e=>invalid.push(e.message))
  await page.route('**/file/home-fixture.webp',r=>r.fulfill({contentType:'image/webp',path:imagePath}))
  await fixtureApi(page,r=>{
    const req=r.request(),u=new URL(req.url()),p=u.pathname.slice(4)
    if(req.method()!=='GET'||req.headers().authorization||!(p in response)){invalid.push(req.method()+' '+p);return r.abort()}
    if(p==='/product/recommend' && !u.searchParams.has('categoryId') && [null,'sort'].includes(u.searchParams.get('orderBy'))){
      invalid.push('unexpected separate default recommendations');return r.abort()
    }
    if(p==='/product/list')queries.push(u.searchParams.get('keyword')||'')
    return r.fulfill({json:{code:200,data:response[p]}})
  })
  return {invalid,queries}
}
async function shot(page:Page,info:TestInfo,name:string){
  await page.screenshot({path:info.outputPath(name+'.png'),animations:'disabled',scale:'css'})
}
const seen=(page:Page)=>page.evaluate(()=>JSON.parse(localStorage.getItem('delta-h5:notice-seen:'+location.host)||'[]') as string[])
for(const width of [320,390])test('公告 '+width+'：编辑格式、独立滚动、前后切换和关闭焦点',async({page},info)=>{
  await page.setViewportSize({width,height:width===320?680:844})
  const {invalid}=await setup(page,{'/system/notice/active':[first,extra,second]})
  if(width===390){
    await page.route('**/api/system/config/theme',r=>r.fulfill({json:{code:200,data:{id:'dark',userSwitchEnabled:'false'}}}))
    await page.emulateMedia({reducedMotion:'reduce'})
  }
  await page.goto('/')
  const modal=page.getByRole('dialog',{name:first.title}),body=modal.locator('.notice-body')
  await expect(modal.getByRole('heading',{name:first.title,exact:true})).toBeFocused()
  await expect(modal.getByRole('heading',{level:1,name:'一级标题'})).toBeVisible()
  const span=modal.getByText('编辑器样式')
  await expect(span).toHaveCSS('color','rgb(50, 118, 171)')
  await expect(span).toHaveCSS('font-size','24px')
  await expect(span).toHaveCSS('font-style','italic')
  await expect(span).toHaveCSS('position','static')
  await expect(span.locator('..')).toHaveCSS('text-align','center')
  await expect(modal.getByRole('link',{name:'详情说明'})).toHaveAttribute('rel','noopener noreferrer')
  await expect(modal.getByRole('img',{name:'公告配图'})).toHaveAttribute('src',photo)
  await expect(modal.locator('aside,[data-note]')).toHaveCount(0)
  await expect(modal.locator('ol li')).toHaveText('先预约')
  await expect(modal.locator('ul li')).toHaveText('带好装备')
  // Measure the scroll effect, not the dialog's entrance transform. In reduced
  // motion there is no entry animation to wait for.
  await modal.evaluate(async el=>{
    await new Promise<void>(resolve=>requestAnimationFrame(()=>resolve()))
    await Promise.all(el.getAnimations().map(animation=>animation.finished))
  })
  const before=await modal.boundingBox(),footer=modal.locator('footer'),fy=(await footer.boundingBox())!.y
  expect(before!.height).toBeLessThanOrEqual((page.viewportSize()!.height)*.75)
  await body.evaluate(async el=>{
    el.scrollTop=el.scrollHeight
    await new Promise<void>(resolve=>requestAnimationFrame(()=>resolve()))
  })
  expect(await body.evaluate(el=>el.scrollTop)).toBeGreaterThan(0)
  expect((await footer.boundingBox())!.y).toBeCloseTo(fy,0)
  await modal.getByRole('button',{name:'下一则公告'}).click()
  const short=page.getByRole('dialog',{name:second.title})
  await expect(short.getByRole('button',{name:'下一则公告'})).toBeDisabled()
  expect((await short.boundingBox())!.height).toBeLessThan(before!.height)
  await short.getByRole('button',{name:'上一则公告'}).click()
  await expect(modal.locator('[role=status]')).toHaveText('1 / 2')
  expect(await body.evaluate(el=>el.scrollTop)).toBe(0)
  await shot(page,info,'popup-'+width)
  await page.keyboard.press('Escape')
  await expect(page.getByRole('link',{name:/平台公告/})).toBeFocused()
  expect(await seen(page)).toEqual(['1:r1','2:r2'])
  await page.reload();await expect(page.getByRole('link',{name:/平台公告/})).toBeVisible()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect(invalid).toEqual([])
})

test('公告列表与正文共用居中弹层；完成后回到原行，手动阅读不确认未读公告',async({page},info)=>{
  const {invalid}=await setup(page,{'/system/notice/active':[{...first,popupDisplay:0},extra,{...second,popupDisplay:0}]})
  await page.goto('/')
  const entry=page.getByRole('link',{name:/平台公告/})
  await entry.press('Enter')
  const list=page.getByRole('dialog',{name:'平台公告'})
  const box=(await list.boundingBox())!
  expect(box.y).toBeGreaterThan(24)
  expect(box.y+box.height).toBeLessThan(page.viewportSize()!.height-24)
  expect(Math.abs(box.x+box.width/2-page.viewportSize()!.width/2)).toBeLessThan(2)
  await shot(page,info,'notice-list')
  const row=list.getByRole('button',{name:extra.title})
  await row.click()
  const detail=page.getByRole('dialog',{name:extra.title})
  await expect(detail.getByText('请提前报名')).toBeVisible()
  await expect(page.locator('dialog[open]')).toHaveCount(1)
  await detail.getByRole('button',{name:'我知道了'}).click()
  await expect(entry).toBeFocused();expect(await seen(page)).toEqual(['3:r3']);expect(invalid).toEqual([])
})

test('单条公告没有切换器；每次刷新开启时重新展示，同一会话切换标签不重弹',async({page})=>{
  const {invalid}=await setup(page,{'/public/bootstrap':home({site:{...site,notice_popup_every_visit:'true'}}),'/system/notice/active':[second]})
  await page.goto('/')
  const modal=page.getByRole('dialog',{name:second.title})
  await expect(modal.getByText('周六开放')).toBeVisible()
  await expect(modal.getByRole('navigation')).toHaveCount(0)
  await modal.getByRole('button',{name:'关闭'}).click()
  await page.getByTestId('tabbar').getByRole('link',{name:'分类',exact:true}).click()
  await page.getByTestId('tabbar').getByRole('link',{name:'首页',exact:true}).click()
  await expect(page.getByRole('link',{name:/平台公告/})).toBeVisible()
  await expect(modal).toHaveCount(0)
  await page.reload();await expect(modal).toBeVisible();expect(invalid).toEqual([])
})

test('首页搜索清空、取消、Esc 不跳页，不丢筛选；提交只查一次',async({page})=>{
  const {invalid,queries}=await setup(page)
  await page.goto('/')
  const group=page.getByRole('button',{name:'推荐分组'});await group.click()
  const form=page.getByRole('search',{name:'搜索服务'}),input=form.getByRole('searchbox')
  await expect(page.getByRole('link',{name:'全部分类',exact:true})).toHaveCount(0)
  await expect(page.getByTestId('tabbar').getByRole('link',{name:'分类',exact:true})).toHaveAttribute('href','/catalog')
  await input.fill('未提交');await form.getByRole('button',{name:'清空搜索'}).click()
  await expect(input).toBeFocused();await expect(input).toHaveValue('')
  await expect(form.getByRole('button',{name:'清空搜索'})).toHaveCount(0)
  await input.fill('取消我');await form.getByRole('button',{name:'取消'}).click()
  await expect(form.getByRole('button',{name:'搜索',exact:true})).toBeFocused()
  await input.fill('只试输入');await input.press('Escape')
  await expect(input).toHaveValue('');await expect(group).toHaveAttribute('aria-pressed','true')
  expect(queries).toEqual([])
  await input.fill(' 双人训练 ');await input.press('Enter')
  await expect.poll(()=>queries).toEqual(['双人训练']);await expect(page).toHaveURL(/\/catalog\?q=/)
  expect(invalid).toEqual([])
})

test('满幅裁切的租户轮播：原生触摸滑动、键盘和指示器一致，配置入口实际命中商品',async({page},info)=>{
  await page.setViewportSize({width:320,height:700});await page.emulateMedia({reducedMotion:'reduce'})
  const {invalid}=await setup(page);await page.goto('/')
  const rail=page.getByRole('region',{name:'活动'}),dots=page.getByRole('group',{name:'活动轮播控制'})
  const current=(i:number)=>expect(dots.getByRole('button',{name:'查看第 '+i+' 张活动'})).toHaveAttribute('aria-current','true')
  const pic=rail.getByRole('img',{name:'冬季训练'})
  await expect(pic).toHaveCSS('object-fit','cover');await current(1)
  const initial=(await rail.boundingBox())!
  // Chromium touch input, not a JS mutation of the rail's scrollLeft.
  const cdp=await page.context().newCDPSession(page)
  const x=initial.x+initial.width*.87,y=initial.y+48
  const settled=rail.evaluate(el=>new Promise<void>(resolve=>el.addEventListener('scrollend',()=>resolve(),{once:true})))
  await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x,y}]})
  for(let i=1;i<=8;i++)await cdp.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:x-i*initial.width*.085,y}]})
  await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});await cdp.detach()
  await expect.poll(()=>rail.evaluate(el=>el.scrollLeft)).toBeGreaterThan(initial.width/2)
  await settled
  await rail.focus();await rail.press('End');await current(3)
  await expect(rail.getByRole('link',{name:'训练手册'})).toHaveAttribute('href','https://club.example.invalid/manual')
  await dots.getByRole('button',{name:'查看第 1 张活动'}).click();await current(1)
  expect((await rail.boundingBox())!.height).toBeCloseTo(initial.height,0)
  expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(321)
  await shot(page,info,'home-carousel')
  await expect(rail.getByRole('link',{name:'冬季训练'})).toHaveAttribute('href','/products/42')
  expect(invalid).toEqual([])
})

test('单个后台素材不显示指示器，没有弹窗的公告仍可从首页主动阅读',async({page})=>{
  await setup(page,{'/public/bootstrap':home({banners:[banners[0]!]}),'/system/notice/active':[extra]})
  await page.goto('/')
  await expect(page.getByRole('link',{name:'冬季训练'})).toBeVisible()
  await expect(page.getByRole('group',{name:'活动轮播控制'})).toHaveCount(0)
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await page.getByRole('link',{name:/平台公告/}).click()
  await page.getByRole('dialog').getByRole('button',{name:extra.title}).click()
  await expect(page.getByRole('dialog').getByText('请提前报名')).toBeVisible()
})

test('轮播只显示指示点；点选或滑动后重新计时，键盘焦点和减少动态仍暂停',async({page})=>{
  const settings={...site,banner_transition:'fade',banner_interval_ms:'4500'}
  const {invalid}=await setup(page,{'/public/bootstrap':home({site:settings}),'/system/config/site':settings})
  await page.clock.install()
  await page.goto('/')
  const group=page.getByRole('group',{name:'活动轮播控制'}),rail=page.getByRole('region',{name:'活动'})
  const dot=(n:number)=>group.getByRole('button',{name:'查看第 '+n+' 张活动'})
  const current=(n:number)=>expect(dot(n)).toHaveAttribute('aria-current','true')
  await expect(group.getByRole('button')).toHaveCount(banners.length)
  await current(1);await page.clock.fastForward(3000)
  await dot(2).tap();await current(2)
  await page.clock.fastForward(2500);await current(2)
  await page.clock.fastForward(2100);await current(3)
  await page.clock.fastForward(3000)
  await rail.evaluate(el=>{
    const touch=(x:number)=>new Touch({identifier:1,target:el,clientX:x,clientY:80})
    el.dispatchEvent(new TouchEvent('touchstart',{touches:[touch(50)]}))
    el.dispatchEvent(new TouchEvent('touchend',{changedTouches:[touch(160)]}))
  })
  await current(2);await page.clock.fastForward(2500);await current(2)
  await page.clock.fastForward(2100);await current(3)
  await dot(3).focus();await page.clock.fastForward(10000);await current(3)
  await page.getByRole('button',{name:'推荐分组'}).focus();await page.clock.fastForward(4600);await current(1)
  const changed=page.evaluate(()=>new Promise<void>(resolve=>
    matchMedia('(prefers-reduced-motion: reduce)').addEventListener('change',()=>resolve(),{once:true})))
  await page.emulateMedia({reducedMotion:'reduce'});await page.clock.runFor(50);await changed
  await page.clock.fastForward(10000);await current(1);expect(invalid).toEqual([])
})

test('公告正文只保留允许的链接、图片和排版属性；特殊格式不放宽全站渲染',async({page})=>{
  const {invalid}=await setup(page,{'/system/notice/active':[{...second,content:
    '<p style="position:fixed;letter-spacing:60px;color:#3276ab">局部排版</p><a href="ftp://fixture.invalid/path">不支持的链接</a><img alt="不支持的配图" src="cid:unavailable"><hr><table><tbody><tr><td>正常表格</td></tr></tbody></table>'}]})
  await page.goto('/')
  const doc=page.getByRole('dialog',{name:second.title})
  await expect(doc.getByText('局部排版')).toHaveCSS('color','rgb(50, 118, 171)')
  await expect(doc.getByText('局部排版')).toHaveCSS('position','static')
  await expect(doc.getByText('不支持的链接')).not.toHaveAttribute('href',/./)
  await expect(doc.getByAltText('不支持的配图')).not.toHaveAttribute('src',/./)
  await expect(doc.getByRole('cell',{name:'正常表格'})).toBeVisible()
  expect(invalid).toEqual([])
})

test('横幅四种静态语义：站内原生链接、外链、键盘放大及无效目标无操作',async({page})=>{
  await page.emulateMedia({reducedMotion:'reduce'})
  const {invalid}=await setup(page,{'/public/bootstrap':home({banners:[
    {id:1,title:'类别入口',imageUrl:photo,linkType:'url',linkValue:'/pages/category/index'},
    {id:2,title:'活动外链',imageUrl:photo,linkType:'url',linkValue:'http://club.example.invalid/about'},
    {id:3,title:'海报原图',imageUrl:photo,linkType:'none'},
    {id:4,title:'过期入口',imageUrl:photo,linkType:'url',linkValue:'ftp://unused.invalid/expired'},
  ]})})
  await page.goto('/')
  const rail=page.getByRole('region',{name:'活动'}),local=rail.getByRole('link',{name:'类别入口'})
  await expect(local).toHaveAttribute('href','/catalog')
  const external=rail.getByRole('link',{name:'活动外链'})
  await expect(external).toHaveAttribute('href','http://club.example.invalid/about')
  await expect(external).toHaveAttribute('rel',/noreferrer/)
  await expect(rail.getByRole('img',{name:'过期入口'})).toBeAttached()
  await expect(rail.getByRole('link',{name:'过期入口'})).toHaveCount(0)
  await expect(rail.getByRole('button',{name:/过期入口/})).toHaveCount(0)
  const zoom=rail.getByRole('button',{name:'放大海报原图'})
  const controls=page.getByRole('group',{name:'活动轮播控制'})
  const show=async(i:number)=>{
    const dot=controls.getByRole('button',{name:'查看第 '+i+' 张活动'})
    await dot.click();await expect(dot).toHaveAttribute('aria-current','true')
  }
  await show(3)
  await zoom.focus();await expect(zoom).toBeFocused();await zoom.press('Enter')
  const modal=page.getByRole('dialog',{name:'活动图片预览'})
  await expect(modal.getByRole('img')).toHaveAttribute('src',photo)
  await page.keyboard.press('Escape');await expect(zoom).toBeFocused()
  await show(1)
  await local.press('Enter');await expect(page).toHaveURL(/\/catalog$/)
  expect(invalid).toEqual([])
})
