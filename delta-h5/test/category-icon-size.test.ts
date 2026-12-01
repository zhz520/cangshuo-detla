import {expect, it} from 'vitest'
import {categoryIconSize} from '../src/features/catalog/categoryIconSize'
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
