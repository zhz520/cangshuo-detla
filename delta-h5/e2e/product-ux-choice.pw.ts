import {expect} from '@playwright/test'
import {fixtureApi,test} from './apiFixture'
test('短选项：紧贴触发器、键盘选值、保留路由排序、取消恢复焦点',async({page})=>{
  await fixtureApi(page,r=>r.fulfill({json:{code:200,data:[]}}))
  await page.goto('/catalog')
  const sort=page.getByRole('combobox',{name:'排序'})
  await sort.focus();await sort.press('Enter')
  const menu=page.locator('dialog.choice-panel');await expect(menu).toBeVisible()
  await expect(menu.getByRole('option',{selected:true})).toHaveText('综合排序')
  await menu.getByRole('option',{selected:true}).press('ArrowDown');await page.keyboard.press('Enter')
  await expect(sort).toHaveValue('sales');await expect(page).toHaveURL(/sort=sales/);await expect(menu).toHaveCount(0)
  await sort.tap();await expect(menu).toBeVisible();await page.keyboard.press('Escape')
  await expect(sort).toBeFocused();await expect(sort).toHaveValue('sales')
})
test('长选项：在窄屏搜索规格，库存禁用不丢，确认后更新真实选择控件',async({page})=>{
  await page.setViewportSize({width:320,height:680})
  await fixtureApi(page,r=>{
    const path=new URL(r.request().url()).pathname
    const data=path.endsWith('/product/11')?{id:11,name:'规格选择测试'}:[]
    return r.fulfill({json:{code:200,data}})
  })
  await page.route('**/api/app/product/11/skus',r=>r.fulfill({json:{code:200,data:{required:true,items:Array.from({length:10},(_,i)=>({id:i+1,name:'套餐'+(i+1),price:'12.30',stock:i===9?0:3}))}}}))
  await page.goto('/products/11')
  const sku=page.getByLabel('选择规格');await sku.tap()
  const sheet=page.locator('dialog.choice-sheet');await expect(sheet).toBeVisible()
  const box=await sheet.boundingBox();expect(box!.x).toBeGreaterThanOrEqual(0);expect(box!.x+box!.width).toBeLessThanOrEqual(320)
  await sheet.getByRole('searchbox').fill('套餐10');await expect(sheet.getByRole('option')).toHaveCount(1);await expect(sheet.getByRole('option')).toBeDisabled()
  await sheet.getByRole('searchbox').fill('套餐8');await sheet.getByRole('option').click()
  await expect(sku).toHaveValue('8');await expect(sku).toBeFocused()
})
