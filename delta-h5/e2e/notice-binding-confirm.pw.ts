import {expect} from '@playwright/test'
import {test,fixtureApi} from './apiFixture'

test('通知解绑随原身份失效；浏览器返回另一身份后按后台就绪名单展示，只提交本次确认',async({page},info)=>{
  const path='/account/wechat-notifications'
  await page.setViewportSize({width:320,height:680})
  await page.addInitScript(path=>{
    if(location.pathname!==path)return
    for(const role of ['player','user']) localStorage.setItem('delta-h5:session:'+location.host+':'+role,'local-binding-'+role)
    // Two same-document history entries model opening the customer notification
    // view from a different role. goBack() itself is a real browser traversal.
    if(!history.state){history.replaceState(null,'',path+'?role=player');history.pushState(null,'',path+'?role=user')}
  },path)
  const reads:string[]=[],writes:string[]=[]
  let playerBound=true
  await fixtureApi(page,r=>{
    const req=r.request(),p=new URL(req.url()).pathname
    if(p==='/api/common/wechat/binding'){
      const role=req.headers().authorization==='Bearer local-binding-player'?'player':req.headers().authorization==='Bearer local-binding-user'?'user':''
      expect(role).not.toBe('')
      if(req.method()==='DELETE'){
        writes.push(role);expect(role).toBe('player');playerBound=false
        return r.fulfill({json:{code:200,data:null}})
      }
      expect(req.method()).toBe('GET');reads.push(role)
      return r.fulfill({json:{code:200,data:{enabled:true,licensed:true,bound:role==='user'||playerBound,
        accountName:role==='player'?'打手通知测试号':'客户通知测试号',readyScenarios:role==='player'?[]:['new_order'],templateReady:false}}})
    }
    expect(req.method()).toBe('GET')
    return r.fulfill({json:{code:200,data:{}}})
  })
  await page.goto(path+'?role=user')
  const trigger=page.getByRole('button',{name:'解除绑定',exact:true})
  await expect(page.getByText('客户通知测试号')).toBeVisible()
  await expect(page.getByText('已就绪',{exact:true})).toHaveCount(1)
  await trigger.click()
  await expect(page.getByRole('dialog',{name:'解除客户的通知绑定？'})).toBeVisible()
  await page.goBack()
  await expect(page).toHaveURL(/role=player$/)
  await expect(page.getByText('打手通知测试号')).toBeVisible()
  await expect(page.locator('dialog:modal')).toHaveCount(0)
  await expect(page.getByText('已就绪',{exact:true})).toHaveCount(0)
  expect(writes).toEqual([])
  await trigger.click()
  const panel=page.getByRole('dialog',{name:'解除打手的通知绑定？'})
  await expect(panel.getByRole('button',{name:'取消'})).toBeFocused()
  await page.screenshot({path:info.outputPath('binding-confirm-320.png'),animations:'disabled',scale:'css'})
  await panel.getByRole('button',{name:'确认解绑'}).evaluate(el=>{(el as HTMLButtonElement).click();(el as HTMLButtonElement).click()})
  await expect(page.getByText('待绑定',{exact:true})).toBeVisible()
  expect(writes).toEqual(['player']);expect(reads).toEqual(['user','player','player'])
})
