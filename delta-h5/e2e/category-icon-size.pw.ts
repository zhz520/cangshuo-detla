import {expect, type Locator} from '@playwright/test'
import {test, fixtureApi} from './apiFixture'
import {homeBootstrap} from './fixtures/homeBootstrap'

const icon='/static/category-icons/headset.svg'
const roots=[
  {id:1,name:'小图标',icon,iconSize:24,hasChildren:false},
  {id:2,name:'大图标分类',icon,iconSize:80,hasChildren:true},
  {id:3,name:'默认图标',hasChildren:false},
]
const child={id:4,name:'子分类',icon,iconSize:37}
async function square(link:Locator, size:number, selector='img'){
  const art=link.locator(selector)
  await expect(art).toBeVisible()
  if(selector==='img') await expect.poll(()=>art.evaluate(el=>(el as HTMLImageElement).naturalWidth)).toBeGreaterThan(0)
  const expected=size+'px'
  await expect(art).toHaveCSS('width',expected)
  await expect(art).toHaveCSS('height',expected)
  expect(await art.evaluate(el=>{
    const r=el.getBoundingClientRect(), a=el.closest('a')!.getBoundingClientRect()
    return r.left>=a.left-0.5 && r.right<=a.right+0.5 && r.top>=a.top-0.5 && r.bottom<=a.bottom+0.5
  })).toBe(true)
}

for(const theme of ['default','dark','neumorphism'])test('分类图标实际宽高与窄屏布局 · '+theme, async({page})=>{
  await page.setViewportSize({width:320,height:700})
  await fixtureApi(page,route=>{
    const p=new URL(route.request().url()).pathname
    const data=p==='/api/public/bootstrap'?homeBootstrap({categories:roots}):
      p==='/api/product/category/tree'?roots.map(r=>({...r,children:r.hasChildren?[child]:[]})):
      p==='/api/product/list'?{records:[],pages:0}:[]
    return route.fulfill({json:{code:200,data}})
  })
  await page.route('**/api/system/config/theme',r=>r.fulfill({json:{code:200,data:{id:theme,userSwitchEnabled:'false'}}}))
  await page.goto('/')
  await expect(page.locator('html')).toHaveAttribute('data-theme',theme)
  const home=page.locator('.home-categories')
  const byName=(section:Locator,name:string)=>section.getByRole('link',{name,exact:true})
  const fits=()=>page.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth)
  await square(byName(home,roots[0].name),24)
  await square(byName(home,roots[1].name),80)
  await square(byName(home,roots[2].name),56,'svg')
  expect(await fits()).toBe(true)
  await byName(home,roots[1].name).click()
  const rail=page.getByRole('navigation',{name:'筛选分类'})
  await square(byName(rail,roots[0].name),24)
  await square(byName(rail,roots[1].name),80)
  await square(byName(page.getByRole('navigation',{name:'子分类'}),child.name),37)
  expect(await fits()).toBe(true)
})
