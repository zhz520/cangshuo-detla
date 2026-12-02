import {expect, type Locator} from '@playwright/test'
import {test, fixtureApi} from './apiFixture'
import {homeBootstrap} from './fixtures/homeBootstrap'

const icon='/static/category-icons/headset.svg'
const uploadedIcon='/file/test-category-art.svg'
const portraitIcon='/file/test-category-portrait.svg'
const roots=[
  {id:1,name:'小图标',icon,iconSize:24,hasChildren:false},
  {id:2,name:'大图标分类',icon:uploadedIcon,iconSize:80,iconRadiusEnabled:false,iconRadius:14,hasChildren:true},
  {id:3,name:'默认图标',hasChildren:false},
]
const child={id:4,name:'子分类',icon,iconSize:37,iconRadiusEnabled:true,iconRadius:8}
const portrait={id:5,name:'长图子分类',icon:portraitIcon,iconSize:56,iconRadiusEnabled:true,iconRadius:14}
async function square(link:Locator, size:number, {fallback=false, filter='none', radius='22%', crop}:{fallback?:boolean;filter?:string;radius?:string;crop?:[number,number]}={}){
  const art=link.locator(fallback?'svg':'img')
  await link.scrollIntoViewIfNeeded()
  await expect(art).toBeVisible()
  const expected=size+'px'
  if(!fallback){
    await expect.poll(()=>art.evaluate(el=>(el as HTMLImageElement).naturalWidth)).toBeGreaterThan(0)
    await expect(art).toHaveCSS('object-fit',crop?'cover':'contain')
    if(crop){
      await expect(art).toHaveCSS('border-radius',radius)
      expect(await art.evaluate(el=>[(el as HTMLImageElement).naturalWidth,(el as HTMLImageElement).naturalHeight])).toEqual(crop)
    }
    await expect(art).toHaveCSS('filter',filter)
    const frame=link.locator('.category-art')
    await expect(frame).toHaveCSS('border-radius',radius)
    await expect(frame).toHaveCSS('overflow','hidden')
    await expect(frame).toHaveCSS('width',expected)
    await expect(frame).toHaveCSS('height',expected)
  }
  await expect(art).toHaveCSS('width',expected)
  await expect(art).toHaveCSS('height',expected)
  expect(await art.evaluate(el=>{
    const r=el.getBoundingClientRect(), a=el.closest('a')!.getBoundingClientRect()
    return r.left>=a.left-0.5 && r.right<=a.right+0.5 && r.top>=a.top-0.5 && r.bottom<=a.bottom+0.5
  })).toBe(true)
}

for(const width of [320,390]) for(const theme of ['default','dark','neumorphism'])test('分类图标实际圆角、宽高与窄屏布局 · '+theme+' · '+width, async({page})=>{
  await page.setViewportSize({width,height:700})
  for (const [url,width,height] of [[uploadedIcon,180,60],[portraitIcon,60,180]] as const) {
    await page.route('**'+url,r=>r.fulfill({contentType:'image/svg+xml',
      body:`<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}"><rect width="100%" height="100%" fill="#2968db"/></svg>`}))
  }
  await fixtureApi(page,route=>{
    const p=new URL(route.request().url()).pathname
    const data=p==='/api/public/bootstrap'?{...homeBootstrap(),categories:roots}:
      p==='/api/product/category/tree'?roots.map(r=>({...r,children:r.hasChildren?[child,portrait]:[]})):
      p==='/api/product/list'?{records:[],pages:0}:[]
    return route.fulfill({json:{code:200,data}})
  })
  await page.route('**/api/system/config/theme',r=>r.fulfill({json:{code:200,data:{id:theme,userSwitchEnabled:'false'}}}))
  await page.goto('/')
  await expect(page.locator('html')).toHaveAttribute('data-theme',theme)
  const home=page.locator('.home-categories')
  const byName=(section:Locator,name:string)=>section.getByRole('link',{name,exact:true})
  const fits=()=>page.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth)
  const libraryFilter=theme==='dark'?'brightness(0) invert(1)':'none'
  await square(byName(home,roots[0].name),24,{filter:libraryFilter})
  await square(byName(home,roots[1].name),80,{crop:[180,60],radius:'0px'})
  await square(byName(home,roots[2].name),56,{fallback:true})
  expect(await fits()).toBe(true)
  await byName(home,roots[1].name).click()
  const rail=page.getByRole('navigation',{name:'筛选分类'})
  await square(byName(rail,roots[0].name),24,{filter:libraryFilter})
  await square(byName(rail,roots[1].name),80,{crop:[180,60],radius:'0px'})
  const children=page.getByRole('navigation',{name:'子分类'})
  await square(byName(children,child.name),37,{filter:libraryFilter,radius:'8px'})
  await square(byName(children,portrait.name),56,{crop:[60,180],radius:'14px'})
  expect(await fits()).toBe(true)
})
