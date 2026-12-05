import { expect, test } from '@playwright/test'
import { installNoticeReplies } from './fixtures/overlayCases'

for (const [reduced,lite] of [[false,false],[false,true],[true,false]]) test('公告居中层：短拖回弹、关闭、还焦 reduced='+reduced+' lite='+lite,async({page})=>{
  await page.emulateMedia({reducedMotion:reduced?'reduce':'no-preference'})
  await page.addInitScript(lite=>{
    Object.defineProperty(navigator,'deviceMemory',{value:lite?2:8})
    Object.defineProperty(navigator,'hardwareConcurrency',{value:8})
  },lite)
  await installNoticeReplies(page)
  await page.goto('/inbox?section=announcements')
  const opener=page.locator('.notice-list-row').first(),panel=page.locator('dialog.notice-modal:modal')
  await opener.click()
  await expect(panel).toBeVisible()
  const style=await panel.evaluate(el=>({frost:getComputedStyle(el,'::backdrop').backdropFilter,
    time:getComputedStyle(el).transitionDuration,origin:getComputedStyle(el).getPropertyValue('--overlay-enter')}))
  expect(style.frost).toBe(reduced||lite?'none':'blur(4px)')
  if(reduced)expect(style.time).toBe('0s')
  else expect(style.origin).toBe('scale(.92)')
  await panel.evaluate(el=>Promise.allSettled(el.getAnimations().map(a=>a.finished)))
  const rect=(await panel.locator('h2').boundingBox())!,x=rect.x+8,y=rect.y+8
  await page.mouse.move(x,y);await page.mouse.down();await page.mouse.move(x+14,y+28,{steps:5})
  expect(await panel.evaluate(el=>el.hasAttribute('data-center-dragging'))).toBe(!reduced)
  await page.waitForTimeout(120);await page.mouse.up()
  await expect(panel).toBeVisible()
  await expect.poll(()=>panel.getAttribute('data-center-dragging')).toBeNull()
  await page.mouse.move(x,y);await page.mouse.down();await page.mouse.move(x,y+135,{steps:10});await page.mouse.up()
  if(reduced){await expect(panel).toBeVisible();await page.keyboard.press('Escape')}
  await expect(panel).toHaveCount(0)
  await expect(opener).toBeFocused()
  await opener.click();await expect(panel).toBeVisible();await panel.getByRole('button',{name:'关闭'}).click()
  await expect(opener).toBeFocused()
})
