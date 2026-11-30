import { afterEach,beforeEach,expect,it,vi } from 'vitest'
import { effectScope,ref } from 'vue'
const { request }=vi.hoisted(()=>({request:vi.fn()}))
vi.mock('../src/integrations/http',()=>({request,maintenanceEvent:'delta:maintenance-required'}))
const policy='/system/config/site',bootstrap='/public/bootstrap'
const disabled={age_confirmation_enabled:'false'}
const bundle=(price:string)=>({site:{site_name:'店铺'},banners:[],categories:[],products:[{id:7,name:'测试服务',price}]})
// The generated-contract adapter projects a new four-field wrapper. The visit's
// product array is transferred, not re-fetched or copied from a previous visit.
function expectProjected(actual:unknown, fresh:ReturnType<typeof bundle>){
  expect(actual).toStrictEqual(fresh)
  expect(actual).not.toBe(fresh)
  expect((actual as typeof fresh).products).toBe(fresh.products)
}
const calls=()=>request.mock.calls.map(([path])=>path)
const flush=()=>new Promise<void>(resolve=>setImmediate(resolve))
function held<T>(){
  let resolve!:(v:T)=>void
  const promise=new Promise<T>(r=>resolve=r)
  return {promise,resolve}
}
beforeEach(()=>{
  vi.resetModules();request.mockReset()
  vi.stubGlobal('location',{pathname:'/',search:'',hash:''})
  vi.stubGlobal('document',Object.assign(new EventTarget(),{hidden:false}))
  vi.stubGlobal('window',new EventTarget())
})
afterEach(async()=>{
  const { discard }=await import('../src/app/homeWindow')
  discard();vi.unstubAllGlobals()
})

it('hands a fully prepared disabled-policy home to Vue synchronously and exactly once',async()=>{
  const gate=held<typeof disabled>(),initial=bundle('14.00'),later=bundle('19.00')
  request.mockReturnValueOnce(gate.promise).mockResolvedValueOnce(initial).mockResolvedValueOnce(later)
  const {prepareEntryPolicy,takePreparedDisabledHome}=await import('../src/app/entryPolicy')
  const {createHomeResource}=await import('../src/app/homeResource')
  const scope=effectScope(),visible=ref(false)
  try{
    const resource=scope.run(()=>createHomeResource(()=>visible.value))!
    prepareEntryPolicy()
    expect(takePreparedDisabledHome()).toBe(false)
    expect(calls()).toEqual([policy])
    gate.resolve(disabled);await flush()
    expect(takePreparedDisabledHome()).toBe(true)
    expect(takePreparedDisabledHome()).toBe(false)
    visible.value=true
    expectProjected(resource.data.value,initial)
    expect(resource.pending.value).toBe(false)
    expect(calls()).toEqual([policy,bootstrap])
    visible.value=false
    expect(resource.data.value).toBeUndefined()
    visible.value=true;await flush()
    expectProjected(resource.data.value,later)
    expect(calls()).toEqual([policy,bootstrap,bootstrap])
  }finally{scope.stop()}
})

it.each([{age_confirmation_enabled:'true'},{},{age_confirmation_enabled:'unexpected'}])(
  'does not speculate a home read or consume a non-disabled policy: %o',async value=>{
    request.mockResolvedValue(value)
    const {prepareEntryPolicy,takePreparedDisabledHome,takeEntryPolicy}=await import('../src/app/entryPolicy')
    prepareEntryPolicy();await flush()
    expect(takePreparedDisabledHome()).toBe(false)
    expect(await takeEntryPolicy(new AbortController().signal)).toEqual(value)
    expect(calls()).toEqual([policy])
  })

it('keeps a policy error on the gate and retries with a new policy read',async()=>{
  const error=new Error('policy unavailable')
  request.mockRejectedValueOnce(error).mockResolvedValueOnce(disabled)
  const {prepareEntryPolicy,takePreparedDisabledHome,takeEntryPolicy}=await import('../src/app/entryPolicy')
  prepareEntryPolicy();await flush()
  expect(takePreparedDisabledHome()).toBe(false)
  await expect(takeEntryPolicy(new AbortController().signal)).rejects.toBe(error)
  expect(await takeEntryPolicy(new AbortController().signal)).toBe(disabled)
  expect(calls()).toEqual([policy,policy])
})

it.each([['/catalog','',''],['/','?code=fixture',''],['/','','#/pages/index/index']])(
  'keeps the speculative path off deep links, queries and callbacks: %s%s%s',async(pathname,search,hash)=>{
    Object.assign(location,{pathname,search,hash})
    request.mockResolvedValue(disabled)
    const {prepareEntryPolicy,takePreparedDisabledHome}=await import('../src/app/entryPolicy')
    prepareEntryPolicy();await flush()
    expect(takePreparedDisabledHome()).toBe(false)
    expect(calls()).toEqual([policy])
  })

it('still joins a pending bootstrap instead of issuing another read',async()=>{
  const slow=held<ReturnType<typeof bundle>>()
  request.mockResolvedValueOnce(disabled).mockReturnValueOnce(slow.promise)
  const {prepareEntryPolicy,takePreparedDisabledHome}=await import('../src/app/entryPolicy')
  const {takeReadyPublicHome,takePublicHome}=await import('../src/app/homeWindow')
  prepareEntryPolicy();await flush()
  expect(takePreparedDisabledHome()).toBe(true)
  expect(takeReadyPublicHome()).toBeUndefined()
  const operation=takePublicHome(new AbortController().signal)
  const fresh=bundle('24.00');slow.resolve(fresh)
  expectProjected(await operation,fresh)
  expect(takeReadyPublicHome()).toBeUndefined()
  expect(calls()).toEqual([policy,bootstrap])
})

it('discards a hidden window even if its aborted transport later resolves',async()=>{
  const slow=held<ReturnType<typeof bundle>>(),fresh=bundle('31.00')
  request.mockResolvedValueOnce(disabled).mockReturnValueOnce(slow.promise).mockResolvedValueOnce(fresh)
  const {prepareEntryPolicy,takePreparedDisabledHome}=await import('../src/app/entryPolicy')
  const {takeReadyPublicHome,takePublicHome}=await import('../src/app/homeWindow')
  prepareEntryPolicy();await flush()
  Object.assign(document,{hidden:true});document.dispatchEvent(new Event('visibilitychange'))
  expect(request.mock.calls[1][1].signal.aborted).toBe(true)
  expect(takePreparedDisabledHome()).toBe(false)
  slow.resolve(bundle('99.00'));await flush()
  Object.assign(document,{hidden:false})
  expect(takeReadyPublicHome()).toBeUndefined()
  expectProjected(await takePublicHome(new AbortController().signal),fresh)
  expect(calls()).toEqual([policy,bootstrap,bootstrap])
})
