import { test as base,type Page,type Route } from '@playwright/test'
const agePolicy=(url:URL)=>url.pathname==='/api/system/config/site'&&url.searchParams.get('view')==='age-confirmation'
export const test=base.extend({
  page:async({page},use)=>{
    await page.route(agePolicy,route=>route.fulfill({json:{code:200,data:{age_confirmation_enabled:'false'}}}))
    await use(page)
  },
})
/** Inject only the app shell's public theme read; keep private route assertions in each scenario. */
export function fixtureApi(page:Page,handle:(route:Route)=>unknown){
  return page.route('**/api/**',async route=>{
    const url=new URL(route.request().url())
    if(agePolicy(url))return route.fallback()
    if(url.pathname==='/api/system/config/theme'){
      if(route.request().headers().authorization)throw new Error('Public theme request must not send credentials')
      await route.fulfill({json:{code:200,data:{id:'default',userSwitchEnabled:'false'}}})
      return
    }
    if(route.request().method()==='GET' && /\/api\/app\/product\/\d+\/skus$/.test(url.pathname)){
      await route.fulfill({json:{code:200,data:{required:false,items:[]}}})
      return
    }
    try {
      await handle(route)
    } catch (error) {
      // The shell reads the public store name for every document title. Older
      // strict fixtures predate that read; keep their private-endpoint checks
      // intact while supplying an empty, credential-free site projection.
      if(url.pathname==='/api/system/config/site' && !url.searchParams.has('view') && !route.request().headers().authorization){
        await route.fulfill({json:{code:200,data:{}}}).catch(()=>{})
        return
      }
      throw error
    }
  })
}
