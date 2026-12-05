import { test, expect } from '@playwright/test'
import { readFileSync } from 'node:fs'
import ts from 'typescript'

// Exercise the actual compositor and geometry, independent of network fixtures.
const source=readFileSync(new URL('../../contracts/grid-list-morph.ts', import.meta.url),'utf8')
const moduleURL='data:text/javascript;base64,'+Buffer.from(ts.transpile(source,{
  target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext,
})).toString('base64')
for(const width of [320,390])test('only near-viewport cards fly on explicit toggles at '+width,async({page})=>{
  await page.setViewportSize({width,height:700})
  await page.setContent('<meta name="viewport" content="width=device-width,initial-scale=1"><style>*{box-sizing:border-box}main{display:grid;grid-template-columns:1fr 1fr}main.list{grid-template-columns:1fr}article{height:100px}main.list article{height:60px}i{display:block;width:40px;height:35px}</style><main></main>')
  const result=await page.evaluate(async url=>{
    const root=document.querySelector('main')!
    const add=()=>{const el=document.createElement('article');el.dataset.morphKey=''+root.childElementCount;el.innerHTML='<i data-morph-cover></i><strong>鍗＄墖</strong>';root.append(el)}
    for(let i=0;i<400;i++)add()
    const {createLayoutMorph}=await import(url)
    const morph=createLayoutMorph(root)
    const frame=()=>new Promise<void>(done=>requestAnimationFrame(()=>requestAnimationFrame(()=>done())))
    // IntersectionObserver delivery is a separate task; rAF alone is not a readiness signal.
    await new Promise<void>(ready=>{
      const probe=new IntersectionObserver(entries=>{if(entries.some(e=>e.isIntersecting)){probe.disconnect();ready()}})
      probe.observe(root.firstElementChild!)
    })
    const measured=new Set<Element>(),read=Element.prototype.getBoundingClientRect
    Element.prototype.getBoundingClientRect=function(){measured.add(this);return read.call(this)}
    try{
      const toggle=(mode:string)=>morph.switchTo(mode,()=>root.classList.toggle('list',mode==='list'))
      await toggle('list');const first=root.getAnimations({subtree:true}).length
      await frame();await toggle('grid')
      const animated=root.querySelector('article')!.getAnimations().length
      const before=measured.size;add();await frame()
      return {first,animated,before,after:measured.size,offscreen:measured.has(root.lastElementChild!.previousElementSibling!),list:root.classList.contains('list')}
    }finally{morph.dispose();Element.prototype.getBoundingClientRect=read}
  },moduleURL)
  expect(result.first).toBeGreaterThan(0);expect(result.animated).toBe(1)
  expect(result.offscreen).toBe(false);expect(result.before).toBeLessThanOrEqual(128)
  expect(result.after).toBe(result.before);expect(result.list).toBe(false)
})
test('reduced motion commits layout without measuring or animating',async({page})=>{
  await page.emulateMedia({reducedMotion:'reduce'})
  await page.setContent('<main><article data-morph-key="1">鍟嗗搧</article></main>')
  expect(await page.evaluate(async url=>{
    const root=document.querySelector('main')!, {createLayoutMorph}=await import(url)
    const morph=createLayoutMorph(root)
    await morph.switchTo('list',()=>root.classList.add('list'))
    const ok=root.classList.contains('list') && !root.getAnimations({subtree:true}).length
    morph.dispose();return ok
  },moduleURL)).toBe(true)
})
