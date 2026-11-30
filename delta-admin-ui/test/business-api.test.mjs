import test from 'node:test'
import assert from 'node:assert/strict'
import { register } from 'node:module'

// Only replace transport; all modules and the public re-exports are real.
const moduleURL = code => 'data:text/javascript,' + encodeURIComponent(code)
const transport = moduleURL('export default config => config')
register(moduleURL('export function resolve(s,c,n){return n(s==="@/utils/request"?' + JSON.stringify(transport) + ':s,c)}'), import.meta.url)
const api = await import('../src/api/business.js')
const domains = await Promise.all(['users','players','orders','finance','chat','file-upload'].map(name=>import('../src/api/'+name+'.js')))

test('public business imports are identical to their unique domain exports',()=>{
  const names=domains.flatMap(domain=>Object.keys(domain))
  assert.deepEqual(names.sort(),Object.keys(api).sort())
  for(const domain of domains)for(const [name,fn] of Object.entries(domain))assert.equal(api[name],fn)
})
test('order lists preserve cancellation and filters; callers cannot replace the role-bound path or method',()=>{
  const signal=new AbortController().signal,params={status:'PAID',pageNum:2}
  for(const [fn,role] of [[api.csOrderList,'cs'],[api.adminOrderList,'admin']]){
    const actual=fn(params,{signal,silent:true,url:'/wrong',method:'delete'})
    assert.deepEqual(actual,{url:'/'+role+'/order/list',method:'get',params,signal,silent:true})
  }
})
test('operator roles keep different withdrawal rejection transports; a refund decision does not call payout',()=>{
  assert.deepEqual(api.adminWithdrawReject(83,'fixture'),{url:'/admin/withdraw/83/reject',method:'put',params:{reason:'fixture'}})
  assert.deepEqual(api.csWithdrawReject(83,'fixture'),{url:'/cs/withdraw/83/reject',method:'put',data:{reason:'fixture'}})
  assert.deepEqual(api.adminRefundApprove(71),{url:'/admin/refunds/71/approve',method:'post',data:{}})
  assert.deepEqual(api.adminPlayerDelete(14),{url:'/admin/player/14',method:'delete'})
})
