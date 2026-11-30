import {test,expect} from '@playwright/test'
import {captcha} from './fixtures/captcha'

test('客户 401 回到未登录状态，停止旧请求，重新登录返回原页面',async({page,baseURL})=>{
  await page.clock.install()
  await page.addInitScript(()=>{
    const key='delta-h5:session:'+location.host+':'
    if(!sessionStorage.getItem('seeded')){
      for(const role of ['user','player','cs'])localStorage.setItem(key+role,'fixture-'+role)
      sessionStorage.setItem('seeded','1')
    }
  })
  let rejected=0
  await page.route('**/*',async r=>{
    const req=r.request(),u=new URL(req.url())
    if(u.origin!==baseURL)return r.abort()
    if(!u.pathname.startsWith('/api/'))return r.continue()
    const path=u.pathname.slice(4)
    if(req.headers().authorization==='Bearer fixture-user'){
      rejected++
      return r.fulfill({status:401,json:{code:401,msg:'会话已失效'}})
    }
    const data:Record<string,unknown>={
      '/system/config/site':{age_confirmation_enabled:'false'},'/system/config/theme':{id:'default'},
      '/user/auth/login-policy':{available:true,primaryMethod:'PASSWORD',passwordEnabled:true},
      '/user/auth/captcha':{captchaId:'local',image:captcha},
      '/user/auth/password-login':{token:'fixture-new'},'/user/wallet':{balance:'12.34'},
      '/user/profile':{id:17,nickname:'重新登录成功'},'/player/apply/status':{registered:false}
    }
    return r.fulfill({json:{code:200,data:data[path]??{}}})
  })
  await page.goto('/account?view=mine')
  const login=page.getByRole('link',{name:'登录账号'})
  await expect(login).toBeVisible()
  expect(rejected).toBeGreaterThan(0)
  const baseline=rejected
  await page.evaluate(()=>document.dispatchEvent(new Event('visibilitychange')))
  await page.clock.fastForward(46000)
  await expect(page.getByText('重新读取打手身份')).toHaveCount(0)
  expect(rejected).toBe(baseline)
  expect(await page.evaluate(()=>['user','player','cs'].map(role=>localStorage.getItem('delta-h5:session:'+location.host+':'+role)))).toEqual([null,'fixture-player','fixture-cs'])
  await login.click()
  await expect(page).toHaveURL(/\/login\?redirect=/)
  expect(new URL(page.url()).searchParams.get('redirect')).toBe('/account?view=mine')
  await page.getByLabel('手机号',{exact:true}).fill('1'+'9'.repeat(10))
  await page.getByLabel('密码',{exact:true}).fill('local-fixture')
  await page.getByLabel('图形验证码',{exact:true}).fill('123456')
  await page.getByRole('checkbox').check()
  await page.getByRole('button',{name:'登录',exact:true}).click()
  await expect(page).toHaveURL(/\/account\?view=mine$/)
  await expect(page.getByText('重新登录成功')).toBeVisible()
  await expect(page.getByText('¥12.34')).toBeVisible()
})

test('迟到的旧 401 不覆盖另一个标签页的新用户会话',async({page,context,baseURL})=>{
  let release!:()=>void,seen!:()=>void
  const delayed=new Promise<void>(r=>{release=r}),started=new Promise<void>(r=>{seen=r})
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','fixture-old'))
  await context.route('**/*',async r=>{
    const u=new URL(r.request().url())
    if(u.origin!==baseURL)return r.abort()
    if(u.pathname==='/second-tab')return r.fulfill({contentType:'text/html',body:'<!doctype html>'})
    if(!u.pathname.startsWith('/api/'))return r.continue()
    if(u.pathname==='/api/user/profile' && r.request().headers().authorization==='Bearer fixture-old'){
      seen();await delayed
      return r.fulfill({status:401,json:{code:401}})
    }
    const data=u.pathname==='/api/system/config/site'?{age_confirmation_enabled:'false'}:
      u.pathname==='/api/user/profile'?{id:18,nickname:'新标签页会话'}:{}
    return r.fulfill({json:{code:200,data}})
  })
  await page.goto('/account');await started
  const other=await context.newPage();await other.goto('/second-tab')
  await other.evaluate(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','fixture-fresh'))
  release()
  await expect(page.getByText('新标签页会话')).toBeVisible()
  expect(await other.evaluate(()=>localStorage.getItem('delta-h5:session:'+location.host+':user'))).toBe('fixture-fresh')
})
