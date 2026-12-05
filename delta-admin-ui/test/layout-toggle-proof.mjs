import assert from 'node:assert/strict'
import { mkdir } from 'node:fs/promises'
import path from 'node:path'

export async function inspectToggle(page, area, name, h5) {
  const original=page.viewportSize()
  const root=page.locator(area), toggle=root.locator('.layout-switch'), peer=root.locator('button.el-button').last()
  try {
    for(const width of h5?[320,375,390]:[1440]){
      await page.setViewportSize({width,height:h5?844:900})
      await toggle.scrollIntoViewIfNeeded()
      await page.evaluate(()=>document.fonts.ready)
      const box=await toggle.boundingBox(), adjacent=await peer.boundingBox()
      assert.ok(box && adjacent)
      assert.equal(box.width,h5?44:32)
      assert.equal(box.height,h5?44:32)
      if(!h5)assert.ok(Math.abs(box.y+box.height-adjacent.y-adjacent.height)<=1, name+' toolbar baseline')
      assert.ok(box.x>=0 && box.x+box.width<=width+1)
      assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1))
      const dir=process.env.DELTA_TOGGLE_PROOF
      if(dir){
        await mkdir(dir,{recursive:true})
        await page.screenshot({path:path.join(dir,`admin-${name}-${width}.png`),animations:'disabled',scale:'css'})
      }
    }
  } finally { await page.setViewportSize(original) }
}
