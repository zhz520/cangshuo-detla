import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { iconDrawing } from '../src/shared/entryIcons'
import { createSSRApp, h } from 'vue'
import { renderToString } from 'vue/server-renderer'
import UiIcon from '../src/shared/UiIcon.vue'

describe('shared inline artwork',()=>{
  const sprite=readFileSync(new URL('../src/shared/store-icons.svg',import.meta.url),'utf8')
  it('renders every static name inline in SSR with its own frame, dots and stroke widths',async()=>{
    const names=Array.from(sprite.matchAll(/<symbol id="([^"]+)"/g),m=>m[1])
    expect(names.length).toBeGreaterThanOrEqual(73)
    for (const name of names) {
      const icon=iconDrawing(name)!
      const html=await renderToString(createSSRApp({render:()=>h(UiIcon,{name,size:32})}))
      expect(html.toLowerCase(),name).toContain('viewbox="'+icon.frame.viewBox+'"')
      expect(html,name).toContain('width="32"')
      expect(html,name).toContain('aria-hidden="true"')
      expect(html.match(/pathLength="100"/gi)?.length,name).toBe(icon.parts.length)
      expect(html,name).toContain('data-glyph="'+name.replace(/-active$/,'')+'"')
      expect(html,name).not.toContain('<use')
      expect(html.match(/data-part=/g)?.length,name).toBe(icon.parts.length)
    }
    expect(iconDrawing('tab-home-active')?.frame['stroke-width']).toBe('2.05')
    expect(iconDrawing('category-escort')?.frame.viewBox).toBe('0 0 48 48')
    expect(iconDrawing('svc-player')?.parts.filter(p=>p.attrs['data-part']==='dot')).toHaveLength(2)
    expect(iconDrawing('toString')).toBeUndefined()
  })
  it('preserves visible perforations and orders independent tab parts clockwise or top-to-bottom',()=>{
    expect(iconDrawing('menu-coupon')?.parts[1].attrs).toMatchObject({'stroke-dasharray':'25 31.25',pathLength:'100'})
    // Eight authored units become 100 normalized units; the dash/gap still occupy 2/2.5.
    for(const state of ['','-active']){
      const coordinates=iconDrawing('tab-catalog'+state)!.parts.map(({attrs})=>[attrs.x,attrs.y])
      expect(coordinates).toEqual([['3.5','3.5'],['13.5','3.5'],['13.5','13.5'],['3.5','13.5']])
    }
    for (const [tab,count] of [['orders',3],['messages',2]] as const) for (const state of ['','-active']) {
      const lines=iconDrawing('tab-'+tab+state)!.parts.slice(1)
      expect(lines).toHaveLength(count)
      expect(lines.every(p=>p.attrs['data-part']==='detail' && p.attrs.pathLength==='100')).toBe(true)
    }
  })
})
