import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

test('manual CRUD and atomic batches use admin endpoints; CS keeps its own workflow', async () => {
  const raw = await readFile(new URL('../src/api/orders.js',import.meta.url),'utf8')
  const stub = `const request = Object.assign(config=>config,{
    post:(url,data)=>({url,method:'post',data}),put:(url,data)=>({url,method:'put',data}),
    delete:url=>({url,method:'delete'})})`
  const api = await import('data:text/javascript,'+encodeURIComponent(raw.replace("import request from '@/utils/request'",stub)))
  const draft={userId:'8',productId:'16',skuId:null,remark:'备注'}
  const note={previousRemark:'原备注',remark:'新备注'}
  assert.deepEqual(api.adminOrderCreateManual(draft),{url:'/admin/order/manual',method:'post',data:draft})
  assert.deepEqual(api.adminOrderEditRemark(41,note),{url:'/admin/order/41/remark',method:'put',data:note})
  assert.deepEqual(api.adminOrderDelete(41),{url:'/admin/order/41',method:'delete'})
  for(const action of ['ASSIGN_CS','ASSIGN_PLAYER','DELETE','CANCEL']) {
    const data={action,ids:['41','42'],...(action.startsWith('ASSIGN')?{targetId:'9'}:{})}
    assert.deepEqual(api.adminOrderBatch(data),{url:'/admin/order/batch',method:'post',data})
  }
  assert.equal(api.csOrderAssign(41,9).url,'/cs/order/41/assign/9')
  assert.equal(api.csOrderRefund(41).url,'/cs/order/41/refund')
})
