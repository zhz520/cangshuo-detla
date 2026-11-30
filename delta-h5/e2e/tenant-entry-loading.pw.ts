import {expect,type Page,type Route,type TestInfo} from '@playwright/test'
import {test,fixtureApi} from './apiFixture'
import {createMemoryHistory} from 'vue-router'
import {createAppRouter} from '../src/app/routes'
import {readFileSync} from 'node:fs'

function gate(){
  let release!:()=>void
  const wait=new Promise<void>(done=>{release=done})
  return {wait,release}
}
const ok=(r:Route,data:unknown)=>r.fulfill({json:{code:200,data}})
async function shot(page:Page,info:TestInfo,name:string){
  const path=info.outputPath(name+'.png')
  await page.screenshot({path,scale:'css',animations:'disabled'})
  await info.attach(name,{path,contentType:'image/png'})
}
test('设置外观：按租户给的选项切换，键盘可选且没有实心色块',async({page},info)=>{
  await page.setViewportSize({width:320,height:680})
  await fixtureApi(page,r=>ok(r,{}))
  await page.route('**/api/system/config/theme',r=>ok(r,{id:'default',userSwitchEnabled:'true',userThemeOptions:'dark,default'}))
  await page.goto('/account/services')
  const group=page.getByRole('radiogroup',{name:'显示主题'}), automatic=group.getByRole('radio',{name:'跟随站点'})
  await automatic.focus();await automatic.press('ArrowRight')
  const dark=group.getByRole('radio',{name:'深色'})
  await expect(dark).toBeFocused();await expect(dark).toHaveAttribute('aria-checked','true')
  await expect(dark).toHaveCSS('background-color','rgba(0, 0, 0, 0)')
  await expect(page.locator('html')).toHaveAttribute('data-theme','dark')
  await expect(group.locator('[tabindex="0"]')).toHaveCount(1)
  await dark.press('Home');await expect(automatic).toBeFocused();await expect(automatic).toHaveAttribute('aria-checked','true')
  await expect(page.locator('html')).toHaveAttribute('data-theme','default')
  await shot(page,info,'settings-appearance')
})

test('warm paint precedes the app bundle; a revoked tenant option is never restored as permission',async({page},info)=>{
  await page.emulateMedia({colorScheme:'light'})
  let policy={id:'default',userSwitchEnabled:'true',userThemeOptions:'default,dark'}
  await fixtureApi(page,r=>ok(r,{}))
  await page.route('**/api/system/config/theme',r=>{
    expect(r.request().headers().authorization).toBeUndefined()
    return ok(r,policy)
  })
  await page.goto('/account/services')
  const chooser=page.getByRole('radiogroup',{name:'显示主题'})
  await page.getByRole('radio',{name:'深色'}).click()
  await expect(page.locator('html')).toHaveAttribute('data-theme','dark')
  const shell=page.locator('script[type=module][src^="/assets/index-"],script[type=module][src="/src/main.ts"]')
  await expect(shell).toHaveCount(1)
  const entry=new URL((await shell.getAttribute('src'))!,page.url()).pathname
  const bundle=gate()
  policy={id:'neumorphism',userSwitchEnabled:'false',userThemeOptions:''}
  await page.route(url=>url.pathname===entry,async r=>{await bundle.wait;await r.continue()})
  try {
    await page.goto('/account/services',{waitUntil:'commit'})
    await expect(page.locator('#boot-pending')).toBeVisible()
    await expect(page.locator('html')).toHaveAttribute('data-theme','dark',{timeout:2500})
    await expect(page.locator('html')).toHaveCSS('color-scheme','dark')
    await expect(page.locator('#boot-pending delta-skeleton')).toHaveAttribute('data-layout','settings')
    await expect(chooser).toHaveCount(0)
    await shot(page,info,'warm-before-bundle')
  }finally{bundle.release()}
  await expect(page.locator('html')).toHaveAttribute('data-theme','neumorphism')
  await expect(page.locator('#content')).toBeVisible()
  await expect(chooser).toHaveCount(0)
  expect(await page.evaluate(()=>localStorage.getItem('delta-h5:theme:'+location.host))).toBeNull()
})

test('cold failure follows live OS preference; expired and foreign paint cannot enable options',async({page})=>{
  await page.addInitScript(()=>{
    localStorage.setItem('delta-h5:paint:'+location.host,JSON.stringify({id:'default',until:Date.now()-1}))
    localStorage.setItem('delta-h5:paint:another.invalid',JSON.stringify({id:'default',until:Date.now()+60000}))
    localStorage.setItem('delta-h5:theme:'+location.host,'default')
  })
  await fixtureApi(page,r=>ok(r,{}))
  await page.route('**/api/system/config/theme',r=>r.fulfill({status:503,json:{code:503}}))
  await page.emulateMedia({colorScheme:'dark'})
  await page.goto('/account/services')
  await expect(page.locator('#content')).toBeVisible()
  await expect(page.locator('html')).toHaveCSS('color-scheme','dark')
  await expect(page.locator('html')).not.toHaveAttribute('data-theme',/.+/)
  await expect(page.getByRole('radiogroup',{name:'显示主题'})).toHaveCount(0)
  await page.emulateMedia({colorScheme:'light'})
  await expect(page.locator('html')).toHaveCSS('color-scheme','light')
})

test('cold tenant policy paints while the initial route chunk is still pending',async({page},info)=>{
  await page.emulateMedia({colorScheme:'dark'})
  const hold=gate()
  let reads=0
  await fixtureApi(page,r=>ok(r,{}))
  await page.route('**/api/system/config/theme',r=>{reads++;return ok(r,{id:'default',userSwitchEnabled:'false'})})
  await page.route(u=>/\/assets\/CatalogView-[^/]+\.js$|\/features\/catalog\/CatalogView\.vue$/.test(u.pathname),
    async r=>{await hold.wait;await r.continue()})
  try{
    await page.goto('/catalog',{waitUntil:'commit'})
    const raw=page.locator('#boot-pending delta-skeleton')
    await expect(raw).toHaveAttribute('data-layout','catalog')
    await expect(page.locator('html')).toHaveCSS('color-scheme','light')
    await expect(page.locator('html')).toHaveAttribute('data-theme','default')
    await expect(raw.locator('.sk-rail')).toBeVisible()
    await shot(page,info,'cold-tenant-before-route')
  }finally{hold.release()}
  await expect(page.locator('#content')).toBeVisible()
  expect(reads).toBe(1)
})

test('same-tenant tabs follow a permitted preference without remounting the active page',async({page,context})=>{
  async function setup(p:Page){
    await fixtureApi(p,r=>ok(r,{}))
    await p.route('**/api/system/config/site?view=age-confirmation',r=>ok(r,{age_confirmation_enabled:'false'}))
    await p.route('**/api/system/config/theme',r=>ok(r,{id:'default',userSwitchEnabled:'true',userThemeOptions:'default,dark'}))
    await p.goto('/account/services')
  }
  await setup(page)
  const chooser=page.getByRole('radiogroup',{name:'显示主题'})
  const before=await page.getByRole('radio',{name:'深色'}).elementHandle()
  const peer=await context.newPage()
  try{
    await setup(peer)
    await peer.getByRole('radio',{name:'深色'}).click()
    await expect(page.getByRole('radio',{name:'深色'})).toHaveAttribute('aria-checked','true');await expect(page.locator('html')).toHaveAttribute('data-theme','dark')
    await peer.getByRole('radio',{name:'跟随站点'}).click()
    await expect(page.getByRole('radio',{name:'跟随站点'})).toHaveAttribute('aria-checked','true');await expect(page.locator('html')).toHaveAttribute('data-theme','default')
    expect(await before!.evaluate(el=>el.isConnected)).toBe(true)
  }finally{await peer.close()}
})

test('a fixture login rechecks public policy without sending the new session to the theme endpoint',async({page})=>{
  let signedIn=false,verifiedAfterLogin=false
  await fixtureApi(page,r=>{
    const path=new URL(r.request().url()).pathname
    if(path.endsWith('/auth/login-policy'))return ok(r,{available:true,passwordEnabled:true,primaryMethod:'PASSWORD'})
    if(path.endsWith('/auth/captcha'))return ok(r,{captchaId:'local-ui-check',image:'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII='})
    if(path.endsWith('/auth/password-login')){
      expect(r.request().method()).toBe('POST')
      signedIn=true;return ok(r,{token:'local-ui-check-only'})
    }
    expect(r.request().method()).toBe('GET')
    return ok(r,{})
  })
  await page.route('**/api/system/config/theme',r=>{
    expect(r.request().method()).toBe('GET');expect(r.request().headers().authorization).toBeUndefined()
    if(signedIn)verifiedAfterLogin=true
    return ok(r,{id:signedIn?'dark':'default',userSwitchEnabled:'false'})
  })
  await page.goto('/login?redirect=%2Faccount%2Fsecurity')
  await expect(page.locator('html')).toHaveAttribute('data-theme','default')
  await page.getByRole('checkbox').check()
  await page.locator('input[type=tel]').fill('13000000000')
  await page.locator('input[type=password]').fill('local-only')
  await page.getByRole('textbox',{name:'图形验证码'}).fill('123456')
  await page.getByRole('button',{name:'登录',exact:true}).click()
  await expect(page).toHaveURL(/\/account\/security$/)
  await expect(page.locator('html')).toHaveAttribute('data-theme','dark')
  expect(verifiedAfterLogin).toBe(true)
})

test('every registered route has an explicit shape; registered legacy links agree',async({page})=>{
  const router=createAppRouter(createMemoryHistory())
  const registered=router.getRoutes().map(r=>{
    const path=r.name==='unavailable'?'/not-registered':r.path.replace(/:id\([^)]*\)/g,'71')
    expect(router.resolve(path).name).toBe(r.name)
    return {path,name:String(r.name)}
  })
  const old=(JSON.parse(readFileSync(new URL('../../contracts/h5-route-migration.json',import.meta.url),'utf8')) as {legacy:string;target:string|null}[])
    .filter((r):r is {legacy:string;target:string}=>!!r.target)
  // Shape lookup belongs to the independently loaded skeleton, not the early theme/policy shell.
  await page.route('**/layout-query',r=>r.fulfill({contentType:'text/html',body:'<!doctype html><meta charset="utf-8"><script src="/entry-skeleton.js"></script>'}))
  await page.goto('/layout-query')
  const paths=[...registered.map(r=>r.path),...old.flatMap(r=>['/#'+r.legacy+'?id=71',r.target.replace(':id','71')])]
  const kinds=await page.evaluate(paths=>{
    const skeleton=customElements.get('delta-skeleton') as CustomElementConstructor & {layoutFor:(path:string)=>string}
    return Object.fromEntries(paths.map(path=>[path,skeleton.layoutFor(path)]))
  },paths)
  for(const r of registered){
    if(r.name==='unavailable')expect(kinds[r.path]).toBe('unavailable')
    else expect(kinds[r.path],r.name+' '+r.path).not.toBe('unavailable')
  }
  for(const r of old)expect(kinds['/#'+r.legacy+'?id=71'],r.legacy).toBe(kinds[r.target.replace(':id','71')])
  expect(kinds).toMatchObject({'/orders':'records','/orders/71':'order','/orders/lookup':'form',
    '/checkout/repeat/71':'checkout','/orders/71/pay':'payment','/work/player':'dashboard',
    '/work/player/orders/71/invite':'directory','/work/player/orders/71/progress':'form',
    '/work/player/messages/by-order/71':'chat','/work/player/earnings':'money',
    '/work/player/withdraw/history/71':'document','/work/player/accounts/edit':'form'})
})

const entries=[
  ['/','home','.sk-shortcuts','.sk-tiles'],['/catalog','catalog','.sk-rail','.sk-thumb'],
  ['/players','players','.sk-avatar','.sk-filter'],['/products/51','product','.sk-cover','.sk-purchase'],
  ['/players/7','player','.sk-backdrop','.sk-album'],['/account','account','.sk-profile','.sk-balance'],
  ['/messages/7','chat','.sk-bubble','.sk-reply'],['/orders/5/pay','payment','.sk-price','.sk-purchase'],
  ['/complaints/new','form','.sk-search','.sk-action'],['/legal/terms','document','.sk-lines','.sk-facts'],
] as const
for(const [index,[path,kind,a,b]] of entries.entries()){
  const width=index%2===0?320:390
  test('policy wait uses '+kind+' structure at '+width+' without loading business data',async({page},info)=>{
    await page.setViewportSize({width,height:width===320?660:844})
    const hold=gate(),unexpected:string[]=[]
    await fixtureApi(page,r=>{
      // Non-home shells can read public flags; an unapproved home must not fetch the full site or bootstrap.
      const url=new URL(r.request().url())
      if(kind!=='home'&&url.pathname==='/api/system/config/site'&&!url.search&&r.request().method()==='GET'&&!r.request().headers().authorization)return ok(r,{})
      unexpected.push(url.pathname);return r.abort()
    })
    await page.route('**/api/system/config/site?view=age-confirmation',async r=>{
      await hold.wait;await ok(r,{age_confirmation_enabled:'true'})
    })
    try{
      await page.goto(path)
      const sk=page.locator('.entry-loading delta-skeleton[scope=entry]')
      await expect(sk).toHaveAttribute('data-layout',kind)
      await expect(sk.locator('.sk-toolbar')).toBeVisible()
      await expect(sk.locator(a).first()).toBeVisible();await expect(sk.locator(b).first()).toBeVisible()
      expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBe(width)
      await expect(page.locator('#content')).toHaveCount(0)
      await expect(sk.locator('button,a,input')).toHaveCount(0)
      if(index<6)await shot(page,info,kind+'-'+width)
    }finally{hold.release()}
    await expect(page.getByRole('dialog',{name:'您是否已满 18 岁？'})).toBeVisible()
    expect(unexpected).toEqual([])
  })
}

test('a slow SKU read leaves the product visible and replaces only its local region',async({page},info)=>{
  const hold=gate()
  await fixtureApi(page,r=>{
    const path=new URL(r.request().url()).pathname
    const data:Record<string,unknown>={
      '/api/system/config/site':{},'/api/app/product/51':{id:51,name:'本地训练预约',price:20},
      '/api/product/flash-sale/active':{active:false},'/api/order/review/product/51':{records:[],pages:1},
    }
    expect(data,path).toHaveProperty(path);return ok(r,data[path])
  })
  await page.route('**/api/app/product/51/skus',async r=>{
    await hold.wait;await ok(r,{required:true,items:[{id:1,name:'本地双人档',price:30,stock:2}]})
  })
  const heading=page.getByRole('heading',{name:'本地训练预约'})
  try{
    await page.goto('/products/51')
    await expect(heading).toBeVisible()
    const local=page.getByRole('region',{name:'读取商品规格'}).locator('[aria-busy=true] delta-skeleton[scope=region]')
    await expect(local).toHaveAttribute('data-layout','product')
    expect((await local.boundingBox())!.height).toBeLessThan(80)
    await expect(page.locator('delta-skeleton[scope=entry]')).toHaveCount(0)
    await shot(page,info,'product-local')
  }finally{hold.release()}
  await expect(page.getByRole('combobox',{name:'选择规格'})).toContainText('本地双人档')
  await expect(heading).toBeVisible()
})
