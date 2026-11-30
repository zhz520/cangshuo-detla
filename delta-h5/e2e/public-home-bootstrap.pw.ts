import { expect,test,type Page } from '@playwright/test'

const bootstrap='/api/public/bootstrap', site='/api/system/config/site'
const services='/api/product/recommend'
function latch(){
  let release!:()=>void
  const wait=new Promise<void>(done=>{release=done})
  return {wait,release}
}
async function setup(page:Page,opts:{gate?:ReturnType<typeof latch>;required?:boolean;holdFirst?:ReturnType<typeof latch>;failFirst?:boolean}={}){
  const reads:{path:string;view:string|null;sort:string|null}[]=[],writes:string[]=[]
  let sequence=0
  await page.route('**/api/**',async r=>{
    const req=r.request(),u=new URL(req.url()),p=u.pathname
    if(req.method()!=='GET'||req.headers().authorization){writes.push(req.method()+' '+p);return r.abort()}
    reads.push({path:p,view:u.searchParams.get('view'),sort:u.searchParams.get('orderBy')})
    const ok=(data:unknown)=>r.fulfill({json:{code:200,data}}).catch(()=>{})
    if(p===site && u.searchParams.get('view')==='age-confirmation'){
      if(opts.gate)await opts.gate.wait
      return ok({age_confirmation_enabled:opts.required?'true':'false'})
    }
    if(p===site)return ok({site_name:'本地验收站'})
    if(p===bootstrap){
      const n=++sequence
      if(n===1 && opts.holdFirst)await opts.holdFirst.wait
      if(n===1 && opts.failFirst)return r.fulfill({status:503,json:{code:503,msg:'首页读取失败'}})
      return ok({site:{site_name:'本地验收站'},banners:[],categories:[
        {id:7,name:'有子类',hasChildren:true},{id:8,name:'无子类',hasChildren:false}],
        products:[{id:51,name:'本次训练 '+n,price:String(10+n),skuRequired:false}]})
    }
    if(p===services)return ok([{id:51,name:'重新排序训练',price:25,skuRequired:true,skuStartingPrice:19}])
    if(p.endsWith('/config/theme'))return ok({id:'default',userSwitchEnabled:'false'})
    if(p.endsWith('/purchase-feed'))return ok({enabled:false,items:[]})
    if(p.endsWith('/product/list'))return ok({records:[],pages:1})
    return ok([])
  })
  return {reads,writes,count:(p:string)=>reads.filter(x=>x.path===p).length}
}
test('年龄结果和同意先于任何首页商品；一个聚合读得到站名、分类层级与真实规格展示',async({page})=>{
  const gate=latch(),f=await setup(page,{gate,required:true})
  try{
    await page.goto('/',{waitUntil:'domcontentloaded'})
    await expect.poll(()=>f.reads.some(v=>v.view==='age-confirmation')).toBe(true)
    await expect(page.locator('#content')).toHaveCount(0)
    expect(f.count(bootstrap)).toBe(0)
  }finally{gate.release()}
  await page.getByRole('button',{name:'未满 18 岁'}).click()
  await expect(page.getByText('未满 18 岁暂不可进入')).toBeVisible()
  expect(f.count(bootstrap)).toBe(0)
  await page.getByRole('button',{name:'返回',exact:true}).click()
  await page.getByRole('button',{name:'已满 18 岁',exact:true}).click()
  const card=page.locator('a[href="/products/51"]')
  await expect(card).toContainText('¥11.00')
  await expect(page).toHaveTitle('本地验收站')
  await expect(page.getByRole('link',{name:'有子类'})).toHaveAttribute('href',/parent=7/)
  await expect(page.getByRole('link',{name:'无子类'})).toHaveAttribute('href',/category=8/)
  expect(f.count(bootstrap)).toBe(1)
  for(const path of [services,'/api/product/category/tree','/api/system/banner/active'])expect(f.count(path),path).toBe(0)
  await page.getByRole('button',{name:'更多',exact:true}).click()
  await page.getByRole('button',{name:'销量排序'}).click()
  await expect(card).toContainText('¥19.00 起')
  await page.getByRole('button',{name:'更多',exact:true}).click()
  await page.getByRole('button',{name:'综合排序'}).click()
  await expect.poll(()=>f.reads.filter(r=>r.path===services).map(r=>r.sort)).toEqual(['sales','sort'])
  expect(f.writes).toEqual([])
})
test('快速离开就撤销首屏结果；返回再次读取当前推荐，不回填旧价格',async({page})=>{
  const holdFirst=latch(),f=await setup(page,{holdFirst})
  try{
    await page.goto('/',{waitUntil:'domcontentloaded'})
    await expect.poll(()=>f.count(bootstrap)).toBe(1)
    await page.getByTestId('tabbar').getByRole('link',{name:'分类',exact:true}).click()
    await expect(page).toHaveURL(/\/catalog$/)
    await expect(page.getByRole('main')).not.toContainText('本次训练')
  }finally{holdFirst.release()}
  await page.getByTestId('tabbar').getByRole('link',{name:'首页',exact:true}).click()
  await expect(page.locator('a[href="/products/51"]')).toContainText('¥12.00')
  expect(f.count(bootstrap)).toBe(2);expect(f.writes).toEqual([])
})
test('聚合失败显示可重试错误，不当成空店铺；成功冷开不重复读取站点、轮播或价格',async({page})=>{
  const f=await setup(page,{failFirst:true})
  await page.goto('/')
  const error=page.getByRole('alert').filter({hasText:'首页读取失败'})
  await expect(error).toBeVisible()
  await expect(page.locator('a[href="/products/51"]')).toHaveCount(0)
  await error.getByRole('button',{name:'重试'}).click()
  await expect(page.locator('a[href="/products/51"]')).toContainText('¥12.00')
  expect(f.count(bootstrap)).toBe(2)
  const prior=f.reads.length
  await page.reload()
  await expect(page.locator('a[href="/products/51"]')).toContainText('¥13.00')
  expect(f.reads.slice(prior).filter(x=>[site,bootstrap,services,'/api/system/banner/active','/api/product/category/tree'].includes(x.path))
    .map(x=>[x.path,x.view])).toEqual([[site,'age-confirmation'],[bootstrap,null]])
  expect(f.writes).toEqual([])
})
