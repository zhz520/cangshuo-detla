import { readFileSync } from 'node:fs'
import { runInNewContext } from 'node:vm'
import { afterEach, expect, it, vi } from 'vitest'
import { applySiteFont, coreFontUrl, siteFont } from '../src/app/siteFont'

const entry=readFileSync(new URL('../public/entry-shell.js',import.meta.url),'utf8')
const source=readFileSync(new URL('../index.html',import.meta.url),'utf8')
const template=source.replace('data-home-module=""','data-home-module="" data-home-deps="/assets/HomeView-test.css"')
afterEach(()=>vi.unstubAllGlobals())

it('writes only a host-scoped paint hint and rejects arbitrary values before rendering',()=>{
  const map=new Map<string,string>(), host='shop.test:8080'
  const storage={getItem:(k:string)=>map.get(k),setItem:(k:string,v:string)=>map.set(k,v),removeItem:(k:string)=>map.delete(k)}
  const boot=(current:string,ssr=false)=>{
    const root={dataset:{siteFont:ssr?'smiley-sans':undefined as string|undefined},hasAttribute:()=>ssr}
    runInNewContext(entry,{document:{documentElement:root},location:{host:current},localStorage:storage})
    return root.dataset.siteFont
  }
  const el={dataset:{siteFont:''}}
  vi.stubGlobal('document',{documentElement:el});vi.stubGlobal('localStorage',storage);vi.stubGlobal('location',{host})
  applySiteFont('lxgw-wenkai')
  expect(el.dataset.siteFont).toBe('lxgw-wenkai')
  expect(boot(host)).toBe('lxgw-wenkai')
  expect(boot('shop.test:8081')).toBeUndefined()
  expect(boot(host,true)).toBe('smiley-sans')
  storage.setItem('delta-h5:site-font:'+host,'constructor')
  expect(boot(host)).toBeUndefined()
  applySiteFont('__proto__')
  expect(el.dataset.siteFont).toBe('system')
  expect(map.size).toBe(0)
  expect(coreFontUrl('url(https://example.invalid)')).toBeUndefined()
  expect(siteFont(null)).toBe('system')
})

it('SSR and hydration use the request font and only preload its small core; unsafe or missing values never preload',async()=>{
  const {renderHome}=await import('../src/ssr/entry-server')
  const render=(font?:unknown)=>renderHome({template,bootstrap:{site:{age_confirmation_enabled:'false',site_font_family:font},categories:[],banners:[],products:[]}})
  expect(siteFont('source-han-sans-heavy')).toBe('source-han-sans-heavy')
  expect(coreFontUrl('source-han-sans-heavy')).toBe('/static/site-fonts/DeltaHeavy-core.woff2')
  for(const input of ['system','lxgw-wenkai','smiley-sans','source-han-sans','source-han-sans-heavy','source-han-serif','resource-han-rounded','"><script>',undefined]){
    const html=await render(input), id=siteFont(input)
    expect(html).toContain('data-home-ssr data-site-font="'+id+'"')
    expect(html.match(/as="font"/g)?.length??0).toBe(id==='system'?0:1)
    if(coreFontUrl(input))expect(html).toContain('href="'+coreFontUrl(input)+'"')
    const seed=JSON.parse(html.match(/id="delta-home-state">([^<]+)</)![1])
    expect(seed.site.site_font_family).toBe(input===undefined?undefined:id)
  }
})
