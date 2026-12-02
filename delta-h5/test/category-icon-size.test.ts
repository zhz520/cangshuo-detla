import {expect, it} from 'vitest'
import {categoryBorderRadius, categoryIconSize} from '../src/features/catalog/categoryIconSize'
import {projectHome} from '../src/ssr/projectHome'

it.each([
  [24,24], [37,37], [80,80], [0,24], [120,80], [undefined,56], [null,56],
  [NaN,56], [24.3,56], ['80px',56],
])('SSR and client agree on category size %j → %i', (raw, expected)=>{
  const source={site:{age_confirmation_enabled:'false'},banners:[],products:[],
    categories:[{id:1,name:'本地分类',iconSize:raw}]}
  expect(projectHome(source).categories[0].iconSize).toBe(expected)
  expect(categoryIconSize(raw)).toBe(expected)
})

it('server-rendered category reserves the same dimensions as its hydration seed',async()=>{
  const {renderHome}=await import('../src/ssr/entry-server')
  const template='<html lang="zh-CN"><head></head><body data-home-deps="/assets/HomeView-test.css"><!-- home-ssr-slot --><!-- home-ssr-admission --></body></html>'
  const bootstrap={site:{age_confirmation_enabled:'false'},banners:[],products:[],
    categories:[{id:1,name:'本地分类',icon:'/static/category-icons/headset.svg',iconSize:37}]}
  const doc=await renderHome({template,bootstrap})
  const markup=doc.match(/<template id="delta-home-markup">([\s\S]*?)<\/template>/)?.[1] ?? ''
  // The initial SSR HTML must use the same rounded component, not a separate square placeholder.
  expect(markup).toMatch(/<span\b[^>]*class="[^"]*\bcategory-art\b[^"]*"[^>]*>\s*<img[^>]+headset\.svg/)
  expect(markup).toMatch(/<span\b[^>]*style="[^"]*width:\s*37px;\s*height:\s*37px;?[^"]*"[^>]*>\s*<img[^>]+headset\.svg/)
  const seed=doc.match(/<script type="application\/json" id="delta-home-state">([^<]+)<\/script>/)![1]
  expect(JSON.parse(seed).categories[0].iconSize).toBe(37)
})

it.each([
  [undefined,undefined,'22%'], [true,null,'22%'], [false,50,'0px'], [0,14,'0px'],
  [true,0,'0px'], [1,8,'8px'], [true,14,'14px'], [true,50,'50px'],
  [true,51,'22%'], [true,-1,'22%'], [true,4.5,'22%'], [true,'14px','22%'],
])('category radius is the same in SSR markup, its seed and the client (%j, %j)',async(enabled,px,radius)=>{
  const {renderHome}=await import('../src/ssr/entry-server')
  const doc=await renderHome({
    template:'<html lang="zh-CN"><head></head><body data-home-deps="/assets/HomeView-test.css"><!-- home-ssr-slot --><!-- home-ssr-admission --></body></html>',
    bootstrap:{site:{age_confirmation_enabled:'false'},banners:[],products:[],
      categories:[{id:1,name:'分类',icon:'/file/fixture.png',iconSize:41,iconRadiusEnabled:enabled,iconRadius:px}]}
  })
  const seed=JSON.parse(doc.match(/id="delta-home-state">([^<]+)</)![1]).categories[0]
  expect(categoryBorderRadius(enabled,px)).toBe(radius)
  expect(categoryBorderRadius(seed.iconRadiusEnabled,seed.iconRadius)).toBe(radius)
  expect(doc).toContain('width:41px;height:41px;border-radius:'+radius+';')
})
