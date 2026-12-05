import {expect,type Page} from '@playwright/test'
import {test,fixtureApi} from './apiFixture'

async function catalog(page:Page){
  const writes:string[]=[]
  await fixtureApi(page, r=>{
    if(r.request().method()!=='GET'){writes.push(r.request().method());return r.abort()}
    const p=new URL(r.request().url()).pathname
    const data=p==='/api/app/product/11'?{id:11,name:'本地多规格商品',price:10}:[]
    return r.fulfill({json:{code:200,data}})
  })
  await page.route('**/api/app/product/11/skus',r=>r.fulfill({json:{code:200,data:{required:true,
    items:Array.from({length:40},(_,i)=>({id:i+1,name:'时段 '+(i+1),price:'10.00',stock:i===39?0:2}))}}}))
  return writes
}
for(const reduced of [false,true])test('规格弹层：列表自己滚动，窄屏搜索与取消不滚走 '+(reduced?'减少动效':'正常'),async({page},info)=>{
  await page.setViewportSize({width:320,height:620})
  await page.emulateMedia({reducedMotion:reduced?'reduce':'no-preference'})
  const writes=await catalog(page)
  await page.goto('/products/11')
  const sku=page.getByRole('combobox',{name:'选择规格'}), original=await sku.inputValue()
  await sku.focus();await sku.press('Enter')
  const panel=page.getByRole('dialog',{name:'选择规格'}),cancel=panel.getByRole('button',{name:'取消'}),box=panel.getByRole('listbox')
  await expect(cancel).toBeFocused()
  await page.setViewportSize({width:320,height:410})
  // The solver uses rAF, which Element.getAnimations() cannot observe.
  await expect(panel).toHaveAttribute('data-detent',/^\d+$/)
  const head=await cancel.boundingBox(), search=panel.getByRole('searchbox'), searchY=(await search.boundingBox())!.y
  await box.evaluate(el=>el.scrollTo(0,el.scrollHeight))
  expect(await box.evaluate(el=>el.scrollTop)).toBeGreaterThan(0)
  expect((await cancel.boundingBox())!.y).toBeCloseTo(head!.y,0)
  expect((await search.boundingBox())!.y).toBeCloseTo(searchY,0)
  await search.fill('时段 40')
  await expect(box.getByRole('option')).toHaveCount(1);await expect(box.getByRole('option')).toBeDisabled()
  await search.fill('不匹配');await expect(panel.getByRole('status')).toHaveText('没有匹配的选项')
  await page.screenshot({path:info.outputPath('choice-search.png'),scale:'css'})
  await page.keyboard.press('Escape')
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(sku).toBeFocused();await expect(sku).toHaveValue(original)
  await sku.press('Enter') // new menu must not have stale search or two modal owners
  await expect(page.locator('dialog:modal')).toHaveCount(1);await expect(panel.getByRole('searchbox')).toHaveValue('')
  await panel.getByRole('searchbox').fill('时段 25');await page.keyboard.press('ArrowDown');await page.keyboard.press('Enter')
  await expect(sku).toHaveValue('25');await expect(sku).toBeFocused()
  await expect(page.locator('dialog.choice-panel')).toHaveCount(0);expect(writes).toEqual([])
})

test('分类排序：从面板内拖到遮罩不误关，完整点遮罩才取消',async({page})=>{
  const writes=await catalog(page);await page.goto('/catalog')
  const trigger=page.getByRole('combobox',{name:'排序'})
  await trigger.focus();await trigger.press('Enter')
  const panel=page.getByRole('dialog',{name:'排序'})
  await expect(panel.getByRole('option',{selected:true})).toBeFocused()
  const bounds=(await panel.boundingBox())!
  await page.mouse.move(bounds.x+3,bounds.y+5);await page.mouse.down()
  await page.mouse.move(2,2,{steps:4});await page.mouse.up()
  await expect(panel).toBeVisible()
  await page.mouse.click(2,2);await expect(panel).toHaveCount(0);await expect(trigger).toBeFocused()
  expect(new URL(page.url()).searchParams.has('sort')).toBe(false);expect(writes).toEqual([])
})
