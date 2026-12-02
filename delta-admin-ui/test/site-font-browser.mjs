// Local built admin UI, real font files; only API reads/writes use the fixture.
import assert from 'node:assert/strict'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { origin,serveDist,session,ok } from './admin-routes-browser-fixture.mjs'

const moduleId=process.env.QA_PLAYWRIGHT_MODULE||'playwright'
const {chromium}=await import(path.isAbsolute(moduleId)?pathToFileURL(moduleId).href:moduleId)
const close=await serveDist(path.resolve(process.env.DELTA_FONT_ADMIN_DIST||'dist'))
let browser
try {
  browser=await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE||undefined})
  let value='system',writes=0
  const {page,ctx,issues}=await session(browser,{override:({pathname,method,req})=>{
    if(pathname==='/system/config/list')return ok([{id:1,configKey:'site_font_family',configValue:value,configName:'全站字体',valueType:'select',configGroup:'站点配置'}])
    if(method==='PUT'&&pathname==='/system/config/batch'){
      assert.deepEqual(req.postDataJSON(),[{id:1,configKey:'site_font_family',configValue:'source-han-serif'}])
      writes++;value='source-han-serif';return ok(null)
    }
  }})
  await page.goto(origin+'/system/config')
  const picker=page.getByRole('radiogroup',{name:'全站字体'})
  await picker.waitFor()
  assert.equal(await picker.getByRole('radio').count(),6)
  await page.evaluate(()=>document.fonts.ready)
  // Chrome's actual glyph provider, not just the computed font-family declaration.
  const cdp=await ctx.newCDPSession(page);await cdp.send('DOM.enable');await cdp.send('CSS.enable')
  const {root}=await cdp.send('DOM.getDocument')
  const {nodeIds}=await cdp.send('DOM.querySelectorAll',{nodeId:root.nodeId,selector:'.specimen strong, .specimen span, .specimen b'})
  assert.equal(nodeIds.length,18)
  const families=['system','DeltaScript','DeltaDisplay','DeltaSans','DeltaSerif','DeltaRound']
  for(const [i,nodeId] of nodeIds.entries()){
    const {fonts}=await cdp.send('CSS.getPlatformFontsForNode',{nodeId}), expected=families[Math.floor(i/3)]
    console.log(expected,fonts.map(f=>[f.familyName,f.isCustomFont,f.glyphCount]))
    assert.ok(fonts.length>0)
    assert.ok(fonts.every(f=>expected==='system'?!f.isCustomFont:f.isCustomFont&&f.familyName===expected))
  }
  await picker.getByRole('radio',{name:'思源宋体'}).check()
  await page.getByRole('button',{name:'保存更改',exact:true}).click()
  await page.getByText('站点与品牌已保存',{exact:true}).waitFor()
  await page.reload()
  await picker.waitFor()
  assert.ok(await picker.getByRole('radio',{name:'思源宋体'}).isChecked())
  if(process.env.DELTA_FONT_SCREENSHOT)await picker.screenshot({path:process.env.DELTA_FONT_SCREENSHOT})
  assert.equal(writes,1);assert.deepEqual([...issues],[])
  console.log('PASS: six real specimens, one saved enum, reloaded selection')
} finally {await browser?.close();await close()}
