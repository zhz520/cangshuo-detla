import {expect} from '@playwright/test'
import {test} from './apiFixture'
for(const path of ['/','/?invite=fixture','/catalog']){
  test('首屏静态模块提示不预取业务或越过门禁：'+path,async({page})=>{
    const forbidden:string[]=[]
    await page.route('**/api/**',r=>{
      const u=new URL(r.request().url()),age=u.pathname==='/api/system/config/site' && u.searchParams.get('view')==='age-confirmation'
      const publicRead=age || u.pathname==='/api/system/config/theme' || (path==='/catalog' && u.pathname==='/api/system/config/site' && !u.search)
      if(!publicRead||r.request().method()!=='GET'||r.request().headers().authorization){forbidden.push(u.pathname);return r.abort()}
      return r.fulfill({json:{code:200,data:age?{age_confirmation_enabled:'true'}:u.pathname.endsWith('/theme')?{id:'default',userSwitchEnabled:'false'}:{}}})
    })
    await page.goto(path)
    await expect(page.getByRole('button',{name:'已满 18 岁'})).toBeVisible()
    await expect(page.locator('#content')).toHaveCount(0)
    const hint=await page.locator('script[data-home-module]').getAttribute('data-home-module')
    if(process.env.DELTA_E2E_DIST==='1')expect(hint).toMatch(/^\/assets\/HomeView-[\w.-]+\.js$/)
    if(hint)await expect(page.locator('link[rel=modulepreload]').filter({visible:false}).evaluateAll(
      (els,asset)=>els.filter(e=>e.getAttribute('href')===asset).length,hint)).resolves.toBe(path==='/'?1:0)
    if(path==='/'){
      await page.getByRole('button',{name:'未满 18 岁',exact:true}).click()
      await expect(page.getByRole('dialog',{name:'未满 18 岁暂不可进入'})).toBeVisible()
      await expect(page.locator('#content')).toHaveCount(0)
    }
    expect(forbidden).toEqual([])
  })
}

test('首开年龄策略与首页模块并行；失败不放行，重试发新请求',async({page})=>{
  test.skip(process.env.DELTA_E2E_DIST!=='1','Requires the emitted homepage module')
  let release!:()=>void
  const held=new Promise<void>(r=>release=r)
  let policyReads=0,homeModules=0
  const unexpected:string[]=[]
  await page.route('**/assets/HomeView-*.js',async r=>{homeModules++;await held;await r.continue()})
  await page.route('**/api/**',r=>{
    const u=new URL(r.request().url())
    if(u.pathname==='/api/system/config/site'&&u.searchParams.get('view')==='age-confirmation'){
      policyReads++
      return r.fulfill(policyReads===1?{status:502,json:{code:502}}:{json:{code:200,data:{age_confirmation_enabled:'true'}}})
    }
    if(u.pathname!=='/api/system/config/theme'){unexpected.push(u.pathname);return r.abort()}
    return r.fulfill({json:{code:200,data:{id:'default',userSwitchEnabled:'false'}}})
  })
  try{
    await page.goto('/',{waitUntil:'commit'})
    await expect.poll(()=>homeModules).toBe(1)
    await expect.poll(()=>policyReads).toBe(1)
    expect(unexpected).toEqual([])
    await expect(page.locator('#content')).toHaveCount(0)
  }finally{release()}
  await page.getByRole('button',{name:'重新加载'}).click()
  await expect(page.getByRole('button',{name:'已满 18 岁'})).toBeVisible()
  expect(policyReads).toBe(2)
  expect(unexpected).toEqual([])
})
