import { expect } from '@playwright/test'
import { randomBytes } from 'node:crypto'
import { fixtureApi, test } from './apiFixture'

test.use({userAgent:'MicroMessenger/8.0 (isolated binding test)'})

// Do not seed the pending attempt: the regression was a disagreement between
// the URL observed by saveNoticeAttempt and the state returned to this view.
for (const same of [true,false]) test('notice OAuth '+(same?'completes the saved attempt':'rejects a different return state'), async ({page})=>{
  const outgoing=randomBytes(16).toString('hex'), incoming=same?outgoing:randomBytes(16).toString('hex')
  const wx=new URL('https://open.weixin.qq.com/connect/oauth2/authorize')
  wx.search=new URLSearchParams({state:outgoing,redirect_uri:'https://authority.fixture.test/api/wechat/open-platform/binding-callback'}).toString()
  await page.addInitScript(()=>{if(location.hostname==='127.0.0.1')localStorage.setItem('delta-h5:session:'+location.host+':user','user-fixture')})
  const completions:unknown[]=[]
  await fixtureApi(page,route=>{
    const req=route.request(),path=new URL(req.url()).pathname
    if(path.startsWith('/api/common/wechat/binding')){
      expect(req.headers().authorization).toBe('Bearer user-fixture')
      if(path.endsWith('/start'))return route.fulfill({json:{code:200,data:wx.href}})
      if(path.endsWith('/complete')){completions.push(req.postDataJSON());return route.fulfill({json:{code:200,data:null}})}
      return route.fulfill({json:{code:200,data:{licensed:true,enabled:true,bound:!!completions.length}}})
    }
    return route.fulfill({json:{code:200,data:{}}})
  })
  await page.route('https://open.weixin.qq.com/**',route=>route.fulfill({contentType:'text/html',body:'<title>Fixture OAuth</title>'}))
  await page.goto('/account/wechat-notifications')
  await page.getByRole('button',{name:'绑定当前微信'}).click()
  await expect(page).toHaveURL(wx.href)
  await page.goto('/?code=test-code&state='+incoming)
  if(same)await expect(page.getByText('已绑定',{exact:true})).toBeVisible()
  else await expect(page.getByRole('alert')).toHaveText('绑定已失效，请重新发起')
  expect(completions).toEqual(same?[{code:'test-code',state:outgoing}]:[])
  expect(await page.evaluate(()=>sessionStorage.getItem('delta-h5:notice-binding'))).toBeNull()
})
