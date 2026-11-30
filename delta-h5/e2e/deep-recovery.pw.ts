import {homeBootstrap} from './fixtures/homeBootstrap'
import {expect} from '@playwright/test'
import {fixtureApi,test} from './apiFixture'

test('恢复页：错误重试不移动主操作，不重复检查；恢复后才返回首页',async({page})=>{
  await page.setViewportSize({width:320,height:690})
  let calls=0,release:()=>void=()=>{}
  const hold=new Promise<void>(ok=>release=ok)
  await fixtureApi(page,async r=>{
    const path=new URL(r.request().url()).pathname
    if(path==='/api/public/bootstrap')return r.fulfill({json:{code:200,data:homeBootstrap()}})
    if(path.endsWith('/maintenance/status')){
      expect(r.request().method()).toBe('GET')
      if(++calls===1){await hold;return r.fulfill({json:{code:503,msg:'受控读取失败'}})}
      return r.fulfill({json:{code:200,data:{suspended:false,updating:false}}})
    }
    return r.fulfill({json:{code:200,data:[]}})
  })
  await page.goto('/maintenance')
  const panel=page.getByRole('region',{name:'服务暂时停止'}), button=panel.getByRole('button')
  await expect(button).toBeVisible()
  const before=await button.boundingBox()
  await button.click()
  await expect(button).toBeDisabled();await expect(button).toHaveAttribute('aria-busy','true')
  expect((await button.boundingBox())?.y).toBe(before?.y);expect(calls).toBe(1)
  release();await expect(panel.getByRole('status')).toHaveText('未能读取服务状态，请重试')
  expect((await button.boundingBox())?.y).toBe(before?.y)
  await button.click();await expect(page.locator('.shell')).toHaveAttribute('data-view','home')
  expect(calls).toBe(2)
})

test('失效入口：未知深链可用键盘返回商城，不发业务写请求',async({page})=>{
  const writes:string[]=[]
  await fixtureApi(page,async r=>{
    if(r.request().method()!=='GET')writes.push(r.request().method())
    if(new URL(r.request().url()).pathname==='/api/public/bootstrap')return r.fulfill({json:{code:200,data:homeBootstrap()}})
    return r.fulfill({json:{code:200,data:[]}})
  })
  await page.goto('/not-an-existing-route')
  const link=page.getByRole('region',{name:'此页面暂不可用'}).getByRole('link',{name:'返回首页'})
  await link.focus();await expect(link).toBeFocused()
  await page.keyboard.press('Enter');await expect(page.locator('.shell')).toHaveAttribute('data-view','home')
  expect(writes).toEqual([])
})
