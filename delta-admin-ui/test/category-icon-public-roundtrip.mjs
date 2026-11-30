// Local built admin + built storefront, two browser sessions, one mutable category.
// No upstream or configurable base URL. Only a real editor PUT may change the fixture.
import assert from 'node:assert/strict'
import path from 'node:path'
import {fileURLToPath,pathToFileURL} from 'node:url'
import {origin,serveDist,session,ok} from './admin-routes-browser-fixture.mjs'

const categoryId=12701, name='联动验收分类', icon='/static/category-icons/headset.svg'
let row={id:categoryId,name,icon,iconSize:24,status:1,sortOrder:1}
const writes=[]
const moduleId=process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const {chromium}=await import(path.isAbsolute(moduleId)?pathToFileURL(moduleId).href:moduleId)
const stopAdmin=await serveDist(fileURLToPath(new URL('../dist',import.meta.url)))
let browser
try {
  // Each storefront context serves only its built H5 files; never fall through to the admin server.
  const shop=origin, h5Dist=fileURLToPath(new URL('../../delta-h5/dist/',import.meta.url))
  browser=await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined})
  const {page:editor,issues}=await session(browser,{override:({pathname,method,req})=>{
    if(pathname==='/product/category/all' && method==='GET')return ok([row])
    if(pathname==='/product/category' && method==='PUT'){
      const payload=req.postDataJSON()
      assert.equal(payload.id,categoryId)
      writes.push({id:payload.id,from:row.iconSize,to:payload.iconSize})
      row={...row,...payload}
      return ok(null)
    }
  }})
  const viewers=[]
  for(const theme of ['default','dark','neumorphism']){
    const ctx=await browser.newContext({viewport:{width:320,height:700},isMobile:true,hasTouch:true,serviceWorkers:'block'})
    await ctx.routeWebSocket('**/*',socket=>socket.close())
    await ctx.route('**/*',async route=>{
      const req=route.request(), u=new URL(req.url())
      if(u.origin!==shop || req.method()!=='GET' || req.headers().authorization){
        issues.add('unexpected storefront origin/method/credentials');return route.abort()
      }
      if(!u.pathname.startsWith('/api/')){
        const file=path.resolve(h5Dist,req.resourceType()==='document'?'index.html':'.'+decodeURIComponent(u.pathname))
        assert.ok(file.startsWith(h5Dist))
        return route.fulfill({path:file})
      }
      const {id,name,icon,iconSize}=row
      const site={age_confirmation_enabled:'false'}
      const data=u.pathname==='/api/public/bootstrap'?{site,banners:[],products:[],categories:[{id,name,icon,iconSize,hasChildren:false}]}:
        u.pathname==='/api/product/category/tree'?[{id,name,icon,iconSize,children:[]}]:
        u.pathname==='/api/system/config/site'?site:u.pathname==='/api/system/config/theme'?{id:theme,userSwitchEnabled:'false'}:
        u.pathname==='/api/product/list'?{records:[],pages:0}:[]
      return route.fulfill({json:{code:200,data}})
    })
    const page=await ctx.newPage();page.setDefaultTimeout(12000)
    viewers.push({page,theme})
  }

  async function measure(link,size){
    assert.equal(new URL(await link.getAttribute('href'),shop).searchParams.get('category'),String(categoryId))
    const img=link.locator('img');await img.scrollIntoViewIfNeeded()
    const actual=await img.evaluate(async el=>{
      await el.decode()
      const {width,height}=getComputedStyle(el)
      const box=el.getBoundingClientRect(), parent=el.closest('a').getBoundingClientRect()
      return {css:[width,height],box:[box.width,box.height],fits:box.left>=parent.left-.5 && box.right<=parent.right+.5
        && box.top>=parent.top-.5 && box.bottom<=parent.bottom+.5 && document.documentElement.scrollWidth<=innerWidth}
    })
    assert.deepEqual(actual,{css:[size+'px',size+'px'],box:[size,size],fits:true})
    return actual.css
  }
  async function observe(size){
    for(const {page,theme} of viewers){
      const [bootstrap]=await Promise.all([page.waitForResponse(shop+'/api/public/bootstrap'),page.goto(shop+'/')])
      const roots=(await bootstrap.json()).data.categories
      assert.deepEqual(roots.map(r=>[r.id,r.iconSize]),[[categoryId,size]])
      await page.locator('html[data-theme="'+theme+'"]').waitFor({state:'attached'})
      const homeLink=page.locator('.home-categories').getByRole('link',{name,exact:true})
      const home=await measure(homeLink,size)
      const [tree]=await Promise.all([page.waitForResponse(shop+'/api/product/category/tree'),homeLink.click()])
      assert.deepEqual((await tree.json()).data.map(r=>[r.id,r.iconSize]),[[categoryId,size]])
      const catalog=await measure(page.getByRole('navigation',{name:'筛选分类'}).getByRole('link',{name,exact:true}),size)
      console.log(JSON.stringify({theme,id:categoryId,apiSize:size,home,catalog}))
    }
  }
  await editor.goto(origin+'/product/category')
  await observe(24)
  assert.equal(writes.length,0)
  const edit=editor.getByRole('button',{name:'编辑',exact:true}), dialog=editor.getByRole('dialog',{name:'编辑分类'})
  await edit.click()
  const input=dialog.locator('.el-slider input')
  assert.equal(await input.inputValue(),'24')
  await input.fill('80');await input.press('Tab')
  const [readback]=await Promise.all([editor.waitForResponse(origin+'/api/product/category/all'),
    dialog.getByRole('button',{name:'确定'}).click()])
  assert.deepEqual(writes,[{id:categoryId,from:24,to:80}])
  assert.deepEqual((await readback.json()).data.map(r=>[r.id,r.iconSize]),[[categoryId,80]])
  console.log(JSON.stringify({adminPUT:writes[0],readback:80}))
  await observe(80)
  assert.deepEqual([...issues],[])
  console.log('PASS same category: admin save -> public bootstrap/tree -> computed image width and height')
} finally {
  await browser?.close()
  await stopAdmin()
}
