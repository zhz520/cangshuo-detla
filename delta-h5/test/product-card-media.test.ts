import { expect, it } from 'vitest'
import { cardMediaPresentation } from '../src/features/catalog/cardMedia'
import { projectHome } from '../src/ssr/projectHome'

const raw = (mode: string) => JSON.stringify({ mode })
const custom = JSON.stringify({ mode: 'custom', ratio: '3:4', maxHeight: 143, fit: 'scale-down', align: 'bottom', radius: 12 })
const base = { site: { age_confirmation_enabled: 'false', product_card_media: raw('contain') },
  banners: [], categories: [], products: [{ id: 1, name: 'Fixture product', coverImage: '/file/card.png', cardMedia: custom },
  { id: 2, name: 'Fixture site fallback' }] }

it.each([['original','scale-down'],['contain','contain'],['cover','cover'],['fill','fill']])('card mode %s only emits safe fit', (mode, fit) => {
  expect(cardMediaPresentation(raw(mode), raw('fill'))).toEqual({ mode, style: {'--card-media-fit':fit} })
})

it('inherits site/default and admits only bounded custom parameters', () => {
  expect(cardMediaPresentation(undefined, raw('fill')).mode).toBe('fill')
  expect(cardMediaPresentation('{"mode":"cover","style":"evil"}', raw('contain')).mode).toBe('contain')
  expect(cardMediaPresentation(undefined, '{"mode":"custom","height":1000}').mode).toBe('cover')
  expect(cardMediaPresentation(custom, raw('fill'))).toEqual({mode:'custom',style:{
    '--card-media-fit':'scale-down','--card-media-position':'center bottom','--card-media-ratio':'3 / 4',
    '--card-media-height':'auto','--card-media-max-height':'143px','--card-media-radius':'12px'
  }})
  const fixed=JSON.stringify({ mode:'custom', height:120, fit:'contain', align:'left', radius:0 })
  expect(cardMediaPresentation(fixed,raw('cover')).style).toMatchObject({
    '--card-media-ratio':'auto','--card-media-height':'120px','--card-media-max-height':'none'
  })
})

it('the SSR projection retains only the presentation whitelist and emits the same CSS as its hydration seed', async () => {
  expect(projectHome({
    ...base, site:{...base.site,product_card_media:'{"mode":"cover","url":"https://evil.invalid"}'},
    products:[{...base.products[0],cardMedia:'{"mode":"fill","color":"red"}'}]
  })).toEqual({site:{age_confirmation_enabled:'false', banner_image_fit:'cover',
      banner_aspect_ratio:'2.35/1', banner_transition:'slide', banner_autoplay:'true',
      banner_interval_ms:'4500', banner_loop:'true', banner_indicators_visible:'true'}, banners:[], categories:[],
    products:[{id:1,name:'Fixture product',coverImage:'/file/card.png'}]})
  const {renderHome}=await import('../src/ssr/entry-server')
  const template='<html lang="zh-CN"><head></head><body data-home-deps="/assets/HomeView-test.css"><!-- home-ssr-slot --><!-- home-ssr-admission --></body></html>'
  const doc=await renderHome({template,bootstrap:base})
  const seed=JSON.parse(doc.match(/id="delta-home-state">([^<]+)<\/script>/)![1])
  const props=seed.products.map((p: {cardMedia?:string})=>cardMediaPresentation(p.cardMedia,seed.site.product_card_media))
  const html=doc.match(/id="delta-home-markup">([\s\S]*?)<\/template>/)![1]
  expect(props.map((x:{mode:string})=>x.mode)).toEqual(['custom','contain'])
  for(const media of props){
    expect(html).toContain('data-card-media-mode="'+media.mode+'"')
    for (const [k,v] of Object.entries(media.style)) expect(html).toContain(k+':'+v+';')
  }
})
