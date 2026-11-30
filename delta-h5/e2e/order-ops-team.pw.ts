import { expect } from '@playwright/test'
import { fixtureApi, test } from './apiFixture'

test('拒绝后同一打手可重邀；同单新旧决定只针对当前记录', async ({page}) => {
  let generation=1, status='INVITED', mine=7
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':player',crypto.randomUUID()))
  await fixtureApi(page, async route=>{
    const path=new URL(route.request().url()).pathname
    const ok=(data:unknown)=>route.fulfill({json:{code:200,data}})
    const members=()=>[...(generation===2?[{id:1,orderId:21,playerId:7,nickname:'协同甲',status:'REJECTED'}]:[]),
      {id:generation,orderId:21,playerId:7,nickname:'协同甲',status}]
    if(path.endsWith('/config/site'))return ok({})
    if(path.endsWith('/invite-list'))return ok(members())
    if(path.endsWith('/reject-invite') || path.endsWith('/accept-invite')){
      expect(route.request().postDataJSON().memberId).toBe(generation)
      status=path.endsWith('/reject-invite')?'REJECTED':'ACCEPTED'
      return ok(null)
    }
    if(path.endsWith('/profile'))return ok({id:mine,status:'ACTIVE',isOnline:1})
    if(path.endsWith('/work/21'))return ok({id:21,playerId:2,status:'WAITING_TEAMMATE',requiredPlayerCount:2,teammates:members()})
    if(path.endsWith('/progress'))return ok([])
    if(path.endsWith('/teammate/available'))return ok({players:{pages:1,records:[
      {id:7,nickname:'协同甲',activeOrders:2},{id:8,nickname:'协同乙',activeOrders:3}]},maxConcurrent:3})
    if(path.endsWith('/invite-teammate')){
      expect(route.request().postDataJSON().inviteePlayerId).toBe(7)
      generation=2;status='INVITED';return ok(null)
    }
    return route.fulfill({status:404,json:{code:404}})
  })
  await page.goto('/#/pages-player/invite/list')
  await page.getByRole('button',{name:'拒绝邀请',exact:true}).click()
  await page.getByRole('button',{name:'确认拒绝'}).click()
  await expect(page.getByText('已拒绝',{exact:true})).toBeVisible()
  mine=2
  await page.goto('/#/pages-player/order/detail?id=21')
  await page.getByRole('link',{name:'邀请队友'}).click()
  await expect(page.getByRole('button',{name:/协同乙/})).toBeDisabled()
  await page.getByRole('button',{name:/协同甲/}).click()
  await page.getByRole('button',{name:'确认发送邀请'}).click()
  await expect(page.getByText('协同甲 · 待接受')).toBeVisible()
  await expect(page.getByText('协同甲 · 已拒绝')).toBeVisible()
  mine=7
  await page.goto('/#/pages-player/invite/list')
  await page.getByRole('button',{name:'接受邀请',exact:true}).click()
  await page.getByRole('button',{name:'确认接受'}).click()
  await expect(page.getByText('在队',{exact:true})).toBeVisible()
  await expect(page.getByText('已拒绝',{exact:true})).toBeVisible()
})
