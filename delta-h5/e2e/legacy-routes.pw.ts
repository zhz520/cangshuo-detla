import {homeBootstrap} from './fixtures/homeBootstrap'
import { test } from './apiFixture'
import { expect } from '@playwright/test'
import { readFileSync } from 'node:fs'
import { legacyExample } from '../scripts/legacy-link-fixture'
const inventory=JSON.parse(readFileSync(new URL('../../contracts/h5-route-migration.json',import.meta.url),'utf8')) as
  {legacy:string;target:string|null}[]
const registered=inventory.filter(row=>row.target)
for(const offset of [0,30])test(`built client opens legacy routes ${offset+1}–${Math.min(offset+30,registered.length)} without missing page chunks`,async({page})=>{
  test.setTimeout(100000)
  const issues:string[]=[]
  page.on('pageerror',err=>issues.push(err.message))
  page.on('response',response=>{
    const url=new URL(response.url())
    if(url.pathname.startsWith('/assets/') && ((!response.ok() && response.status()!==304) || response.headers()['content-type']?.includes('text/html')))
      issues.push(url.pathname+' '+response.status())
  })
  await page.route('**/api/**',route=>{
    const url=new URL(route.request().url()),path=url.pathname
    if(path==='/api/system/config/site' && url.searchParams.get('view')==='age-confirmation')return route.fallback()
    const site={order_purchase_enabled:'false'}
    const data=path==='/api/public/bootstrap'?homeBootstrap({site}):path.endsWith('/system/config/site')?site:
      path.endsWith('/display/spend-ranking')?{items:[]}:[]
    return route.fulfill({json:{code:200,data}})
  })
  for(const [index,row] of registered.slice(offset,offset+30).entries()){
    const target=row.target!
    await page.goto(`/?routeSmoke=${offset+index}#${legacyExample(row.legacy,target,'314')}`,{waitUntil:'domcontentloaded'})
    await expect(page.getByRole('heading',{level:1}),row.legacy).toBeVisible()
    const current=new URL(page.url())
    expect(current.pathname,row.legacy).toBe(target.replace(':id','314'))
    expect(issues,row.legacy).toEqual([])
  }
})
