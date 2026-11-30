import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect } from '@playwright/test'
import {test,fixtureApi} from './apiFixture'

// The admin switch player.directory.enabled is published by SysConfigController as a string.
for(const target of ['/players','/players/18']) test('目录策略失败不抢跑，重试后遵循后台开关：'+target,async({page})=>{
  let outage=true,reads=0,privateWrites=0
  await fixtureApi(page,r=>{
    const path=new URL(r.request().url()).pathname
    if(r.request().method()!=='GET'){privateWrites++;return r.abort()}
    if(path==='/api/public/bootstrap')return r.fulfill({json:{code:200,data:homeBootstrap({site:{player_directory_enabled:'false'}})}})
    if(path==='/api/system/config/site'){
      if(outage)return r.fulfill({status:503,json:{code:503,message:'店铺设置暂不可用'}})
      return r.fulfill({json:{code:200,data:{player_directory_enabled:'false'}}})
    }
    if(path.includes('/app/players'))reads++
    return r.fulfill({json:{code:200,data:[]}})
  })
  await page.goto(target)
  const alert=page.getByRole('alert')
  await expect(alert).toBeVisible()
  expect(reads).toBe(0)
  outage=false;await alert.getByRole('button',{name:'重试'}).click()
  await expect(page.getByText('本站暂未开放打手目录。')).toBeVisible()
  if(target==='/players'){
    const nav=page.getByRole('navigation',{name:'主导航'})
    await expect(nav.getByRole('link')).toHaveCount(4)
    await expect(nav.getByRole('link',{name:'打手'})).toHaveCount(0)
    await expect(nav.locator('[aria-current="page"]')).toHaveCount(0)
    await nav.getByRole('link',{name:'分类',exact:true}).click()
    await expect(page).toHaveURL(/\/catalog$/)
  }else{
    await page.getByRole('button',{name:'返回',exact:true}).click()
    await expect(page).toHaveURL(/\/$/)
  }
  expect(reads).toBe(0);expect(privateWrites).toBe(0)
})


for(const [from,label,destination] of [
  ['/account/identity','登录后实名认证','/login'],
  ['/wallet/recharge','登录后充值','/login'],
  ['/complaints','登录查看投诉','/login'],
  ['/work/player/withdraw','进入打手工作台','/work/player'],
])test('未登录操作入口可触达且保留原导航：'+from,async({page})=>{
  await page.setViewportSize({width:320,height:660})
  const written:string[]=[]
  await fixtureApi(page,r=>{
    if(r.request().method()!=='GET'){written.push(r.request().method());return r.abort()}
    return r.fulfill({json:{code:200,data:{}}})
  })
  await page.goto(from)
  const action=page.getByRole('link',{name:label,exact:true})
  await expect(action).toBeVisible()
  const rect=await action.boundingBox()
  expect(rect!.width).toBeGreaterThan(100);expect(rect!.height).toBeGreaterThanOrEqual(44)
  await action.focus();await page.keyboard.press('Enter')
  await expect.poll(()=>new URL(page.url()).pathname).toBe(destination)
  if(destination==='/login')expect(new URL(page.url()).searchParams.get('redirect')).toBe(from)
  expect(written).toEqual([])
})
