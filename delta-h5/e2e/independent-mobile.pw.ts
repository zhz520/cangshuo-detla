import {homeBootstrap} from './fixtures/homeBootstrap'
import {expect,type Page} from '@playwright/test'
import {fixtureApi,test} from './apiFixture'

const title='排班调整', caption='排班说明'
const table='<table><tr>'+Array.from({length:16},(_,i)=>'<th>第'+i+'时段</th>').join('')+'</tr></table>'
const markup='<h4>'+caption+'</h4><p style="text-align:center;color:#3276ab">开放时段</p>'+table+'<p>截止时间以排班为准</p>'
const person={id:37,nickname:'岚舟',canOrder:true,isOnline:1}
async function content(page:Page, policy?:Promise<void>, record=person){
  await page.setViewportSize({width:320,height:700})
  await fixtureApi(page,async r=>{
    expect(r.request().method()).toBe('GET')
    const p=new URL(r.request().url()).pathname.slice(4)
    const site={player_directory_enabled:'true',order_purchase_enabled:'true',notice_popup_every_visit:'false'}
    if(p==='/public/bootstrap')await policy
    const data:Record<string,unknown>={
      '/public/bootstrap':homeBootstrap({site}),'/system/config/site':site,
      '/system/notice/active':[{id:1,title,content:markup,popupDisplay:0}],
      '/app/product/11':{product:{id:11,name:'服务 A',price:11,detail:markup}},
      '/app/players':{records:[record],pages:1},'/app/players/37':record,'/app/players/layout':{layout:'list'},
      '/product/list':{records:[{id:11,name:'服务 A'}],pages:1},
    }
    await r.fulfill({json:{code:200,data:data[p]??[]}})
  })
}
for(const path of ['/','/inbox?section=announcements','/work/player/inbox?section=announcements','/products/11']){
  test('同一份编辑器宽表仅在表内滚动 · '+path,async({page})=>{
    await page.emulateMedia({reducedMotion:'reduce'});await content(page);await page.goto(path)
    if(path==='/'){
      await page.getByRole('link',{name:/平台公告/}).click()
      await page.getByRole('dialog').getByRole('button',{name:title}).click()
    }else if(!path.startsWith('/products'))await page.getByRole('button',{name:new RegExp(title)}).click()
    if(!path.startsWith('/products')){
      await expect(page.getByText('开放时段',{exact:true})).toHaveCSS('text-align','center')
      await expect(page.getByRole('heading',{name:caption,level:4})).toBeVisible()
    }
    const region=page.getByRole('region',{name:'表格 1'})
    await expect(region).toBeVisible()
    const following=page.getByText('截止时间以排班为准',{exact:true}),x=(await following.boundingBox())!.x
    await region.focus();await page.keyboard.press('ArrowRight')
    await expect.poll(()=>region.evaluate(el=>el.scrollLeft)).toBeGreaterThan(0)
    expect((await following.boundingBox())!.x).toBeCloseTo(x,0)
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBe(320)
  })
}
test('手动读公告时迟到的后台配置不能取消正文加载',async({page})=>{
  let policyReady!:()=>void,chunkReady!:()=>void,requested!:()=>void
  const policy=new Promise<void>(r=>policyReady=r),chunk=new Promise<void>(r=>chunkReady=r),started=new Promise<void>(r=>requested=r)
  await content(page,policy)
  await page.route(/\/(?:HomeNoticeRichText|noticeContent)(?:-[\w-]+\.js|\.ts)(?:\?|$)/,async r=>{requested();await chunk;await r.continue()})
  try{
    await page.goto('/',{waitUntil:'domcontentloaded'})
    await page.getByRole('link',{name:/平台公告/}).click()
    await page.getByRole('dialog').getByRole('button',{name:title}).click()
    await started
    const settled=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/public/bootstrap')
    policyReady();await settled
    await page.evaluate(()=>new Promise<void>(resolve=>requestAnimationFrame(()=>requestAnimationFrame(()=>resolve()))))
    chunkReady();await expect(page.getByRole('dialog').getByRole('heading',{name:title,exact:true})).toBeVisible()
    await expect(page.getByText('读取公告正文…')).toHaveCount(0)
  }finally{policyReady();chunkReady()}
})
for(const fromProfile of [true,false]){
  test('预约查看主页后返回目录，不再次推入预约 · '+fromProfile,async({page})=>{
    await content(page);await page.goto('/players')
    const row=page.getByRole('article').filter({hasText:person.nickname})
    if(fromProfile){
      await row.getByRole('link',{name:person.nickname,exact:false}).first().click()
      await page.getByRole('link',{name:'指定此打手购买'}).click()
    }else await row.getByRole('link',{name:'预约',exact:true}).click()
    await page.getByRole('link',{name:'查看打手主页'}).click()
    await expect(page).toHaveURL(/\/players\/37$/)
    await page.goBack();await expect(page).toHaveURL(/\/players$/)
  })
}
test('打手资料未明确在线时，不允许预约深链跳过名单的状态判断',async({page})=>{
  await content(page,undefined,{...person,isOnline:2});await page.goto('/players/37?book=1')
  await expect(page.getByRole('heading',{name:person.nickname+' 认证打手',exact:true})).toBeVisible()
  await expect(page.getByRole('region',{name:'选择预约服务'})).toHaveCount(0)
})
