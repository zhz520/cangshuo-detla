import { expect, it } from 'vitest'
import { renderHome } from '../src/ssr/entry-server'

it.each(['true','false'])('SSR renders only the configured banner dots (indicators=%s)',async visible=>{
  const html=await renderHome({
    template:'<html lang="zh-CN"><head></head><body data-home-deps="/assets/HomeView-test.css"><!-- home-ssr-slot --><!-- home-ssr-admission --></body></html>',
    bootstrap:{site:{age_confirmation_enabled:'false',banner_autoplay:'true',banner_indicators_visible:visible},
      banners:[1,2].map(id=>({id,title:'活动 '+id,imageUrl:'/file/test.png',linkType:'product',linkValue:String(id)})),
      categories:[],products:[]}
  })
  expect(html).toContain('aria-roledescription="轮播"')
  expect(html.includes('aria-label="活动轮播控制"')).toBe(visible==='true')
  expect(html.match(/aria-label="查看第 [12] 张活动"/g)?.length??0).toBe(visible==='true'?2:0)
  expect(html).not.toMatch(/aria-label="(?:暂停|继续)轮播"/)
})
