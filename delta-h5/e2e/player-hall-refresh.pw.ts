import {expect} from '@playwright/test'
import {fixtureApi,test} from './apiFixture'

test('接单大厅顶部刷新：连点只读一次，失败保留列表，重试用首屏替换已退出大厅的订单',async({page})=>{
  await page.setViewportSize({width:320,height:700})
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':player','hall-refresh-fixture'))
  await page.routeWebSocket('**/ws/chat',socket=>socket.close())
  let finish!:()=>void
  const gate=new Promise<void>(resolve=>{finish=resolve})
  const reads:{page:string|null,category:string|null}[]=[],writes:string[]=[]
  await fixtureApi(page,async r=>{
    const req=r.request(), url=new URL(req.url())
    if(req.method()!=='GET'){writes.push(url.pathname);return r.abort()}
    let data:unknown=[]
    if(url.pathname==='/api/product/category/tree')data=[{id:7,name:'陪练'}]
    if(url.pathname==='/api/player/order/hall'){
      expect(req.headers().authorization).toBe('Bearer hall-refresh-fixture')
      reads.push({page:url.searchParams.get('pageNum'),category:url.searchParams.get('categoryIds')})
      if(reads.length===2){
        await gate
        return r.fulfill({status:503,json:{code:503,msg:'大厅暂时不可用'}})
      }
      const first=reads.length===1
      data={records:[{id:first?31:32,productName:first?'原大厅订单':'新大厅订单',status:'PAID'}],pages:1}
    }
    return r.fulfill({json:{code:200,data}})
  })
  await page.goto('/work/player/hall?category=7')
  const list=page.getByRole('region',{name:'大厅订单'}),old=list.getByText('原大厅订单')
  await expect(old).toBeVisible()
  const button=page.getByRole('banner').getByRole('button',{name:'刷新大厅'})
  const label=button.getByText('刷新',{exact:true})
  await expect(label).toBeVisible()
  const hit=(await button.boundingBox())!, text=(await label.boundingBox())!
  const title=(await page.getByRole('banner').getByRole('heading',{name:'接单大厅'}).boundingBox())!
  expect(hit.width).toBeGreaterThanOrEqual(44);expect(hit.height).toBeGreaterThanOrEqual(44)
  expect(hit.x).toBeGreaterThanOrEqual(title.x+title.width)
  expect(hit.x+hit.width).toBeLessThanOrEqual(320)
  expect(text.x).toBeGreaterThanOrEqual(hit.x);expect(text.x+text.width).toBeLessThanOrEqual(hit.x+hit.width)
  test.info().annotations.push({type:'320px hall refresh',description:JSON.stringify({hit,text,title})})
  await button.evaluate(el=>{(el as HTMLButtonElement).click();(el as HTMLButtonElement).click()})
  await expect(button).toBeDisabled();await expect(button).toHaveAttribute('aria-busy','true')
  await expect.poll(()=>reads.length).toBe(2)
  await expect(old).toBeVisible()
  finish()
  const alert=page.getByRole('alert').filter({hasText:'大厅暂时不可用'})
  await expect(alert).toBeVisible();await expect(old).toBeVisible();await expect(button).toBeEnabled()
  await alert.getByRole('button',{name:'重试'}).click()
  await expect(list.getByText('新大厅订单')).toBeVisible()
  await expect(old).toHaveCount(0);await expect(alert).toHaveCount(0)
  expect(reads).toEqual(Array(3).fill({page:'1',category:'7'}));expect(writes).toEqual([])
  await page.goto('/work/player/orders')
  await expect(page.getByRole('navigation',{name:'接单状态'})).toBeVisible()
  await expect(page.getByRole('button',{name:'刷新大厅'})).toHaveCount(0)
})
