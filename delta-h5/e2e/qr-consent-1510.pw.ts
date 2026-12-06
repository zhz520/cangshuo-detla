import { expect } from '@playwright/test'
import { test, fixtureApi } from './apiFixture'

test.use({userAgent:'Mozilla/5.0 Mobile MicroMessenger/8.0'})
test('mobile confirmation requires an explicit decision after opening, refreshing and going back', async ({page}) => {
  const sid='a'.repeat(32), writes:string[]=[]
  await fixtureApi(page, async route => {
    const req=route.request(), u=new URL(req.url())
    if (req.method()==='POST') {
      expect(u.pathname).toBe('/api/user/auth/wechat/qr/confirm')
      expect(req.postDataJSON()).toEqual({scanId:sid})
      writes.push(u.pathname)
      return route.fulfill({json:{code:200,data:{status:'CONFIRMED'}}})
    }
    return route.fulfill({json:{code:200,data:{}}})
  })
  await page.goto('/login/wechat-scan?sid='+sid+'&ready=1')
  const button=page.getByRole('button',{name:'确认登录',exact:true})
  await expect(button).toBeVisible()
  await page.reload(); await expect(button).toBeVisible()
  await page.goto('/login/wechat-scan?sid='+sid)
  await expect(page.getByRole('button',{name:'继续验证微信身份'})).toBeVisible()
  await page.goBack(); await expect(button).toBeVisible()
  expect(writes).toEqual([])
  await button.click()
  await expect(page.getByText('已确认登录，请返回电脑或外部浏览器继续操作。')).toBeVisible()
  expect(writes).toHaveLength(1)
})
