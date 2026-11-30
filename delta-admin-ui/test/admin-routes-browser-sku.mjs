import assert from 'node:assert/strict'
import { ok, seededSku } from './admin-routes-browser-fixture.mjs'

// Each PC/H5 journey owns a fresh synthetic product. Other API writes stay forbidden.
export async function runSkuEdit(visit, at) {
  const resource='/product/900001/skus'
  let row={...seededSku}
  const calls=[]
  const edit={name:'合成双人规格',price:69.75,stock:6,enabled:false}
  await visit('product SKU edit → save → server readback → full reload', {
    override:({pathname,method,req})=>{
      if(pathname!==resource)return
      calls.push(method)
      if(method==='GET')return ok([{...row}])
      assert.equal(method,'PUT')
      assert.deepEqual(req.postDataJSON(),{id:row.id,revision:row.revision,...edit})
      row={id:row.id,revision:row.revision+1,...edit}
      return ok(null) // Save returns no row. Only the following GET supplies it.
    }
  },async page=>{
    await page.goto(at('/product/list'))
    await page.getByRole('row').filter({hasText:'合成测试服务'}).getByRole('button',{name:'编辑',exact:true}).click()
    await page.waitForURL(at('/product/edit/900001'))
    const editor=page.getByRole('region',{name:'商品规格'}), item=editor.locator('article')
    await editor.getByRole('button',{name:'编辑规格 '+seededSku.name,exact:true}).click()
    const name=editor.getByRole('textbox',{name:'规格名称'}),price=editor.getByRole('spinbutton',{name:'规格价格'}),stock=editor.getByRole('spinbutton',{name:'可售库存'})
    await name.fill(edit.name)
    await price.fill(String(edit.price)); await price.press('Tab')
    await stock.fill(String(edit.stock)); await stock.press('Tab')
    const enabled=editor.getByRole('switch',{name:'在售'})
    assert.equal(await enabled.isChecked(),true)
    await editor.locator('.el-switch').filter({has:page.getByRole('switch',{name:'在售'})}).locator('.el-switch__core').click()
    assert.equal(await enabled.isChecked(),false)
    await editor.getByRole('button',{name:'保存规格',exact:true}).click()
    async function readback(){
      await item.getByText(edit.name,{exact:true}).waitFor()
      for(const value of ['¥'+edit.price,'可售 '+edit.stock,'已停用'])await item.getByText(value,{exact:true}).waitFor()
      assert.equal(await item.count(),1)
    }
    await readback()
    assert.deepEqual(calls,['GET','PUT','GET'],'save must trigger a new management read')
    await page.reload()
    await readback()
    assert.deepEqual(calls,['GET','PUT','GET','GET'],'reload reads saved SKU without repeating the write')
    console.log('SKU-READBACK',new URL(page.url()).pathname,calls.join(' → '),'revision='+row.revision)
  })
}
