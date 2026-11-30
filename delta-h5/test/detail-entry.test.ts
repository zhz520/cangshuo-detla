import {afterEach,beforeEach,expect,it,vi} from 'vitest'
const {request}=vi.hoisted(()=>({request:vi.fn()}))
vi.mock('../src/integrations/http',()=>({request,positiveId:(x:string)=>x,maintenanceEvent:'delta:maintenance-required'}))
const path='/app/product/73',sku=path+'/skus',site='https://demo.invalid'
const empty={getItem:()=>null}
const wait=()=>new Promise<void>(r=>setImmediate(r))
function held<T>(){let resolve!:(v:T)=>void;const promise=new Promise<T>(r=>resolve=r);return {promise,resolve}}
beforeEach(()=>{
  vi.resetModules();request.mockReset();request.mockImplementation(async (p:string)=>p===sku?{required:true,items:[{id:1,price:17,stock:3}]}:{id:73,price:7})
  vi.stubGlobal('location',{origin:site,host:'demo.invalid',pathname:'/products/73',search:'',hash:''})
  vi.stubGlobal('window',new EventTarget());vi.stubGlobal('document',Object.assign(new EventTarget(),{hidden:false,cookie:'',referrer:site+'/'}))
  vi.stubGlobal('sessionStorage',empty);vi.stubGlobal('localStorage',empty)
})
afterEach(async()=>{(await import('../src/app/detailEntry')).discardDetail();vi.unstubAllGlobals()})
it('starts the two real public reads only after explicit policy approval and transfers each once',async()=>{
 const e=await import('../src/app/detailEntry'),gate=held<{age_confirmation_enabled:string}>(),sig=new AbortController().signal
 e.armDetailVisit(gate.promise,()=>true);expect(request).not.toHaveBeenCalled()
 gate.resolve({age_confirmation_enabled:'false'});await wait()
 expect(request.mock.calls.map(x=>x[0])).toEqual([path,sku])
 expect((await e.readEntryProduct('73',sig)).price).toBe(7);expect((await e.readEntrySkus('73',sig)).required).toBe(true)
 expect(request).toHaveBeenCalledTimes(2)
 request.mockResolvedValue({id:73,price:31})
 expect((await e.readEntryProduct('73',sig)).price).toBe(31);expect(request).toHaveBeenCalledTimes(3)
})
it.each(['required','missing','consumed-policy','hidden','different-referrer','query','hash','cookie','user','guest','malformed','padded','storage-denied'])('no speculation: %s',async mode=>{
 const e=await import('../src/app/detailEntry')
 if(mode==='hidden')Object.assign(document,{hidden:true})
 if(mode==='different-referrer')Object.assign(document,{referrer:site+'/account'})
 if(mode==='query')location.search='?player=3'
 if(mode==='hash')location.hash='#callback'
 if(mode==='cookie')document.cookie='test=1'
 if(mode==='user')vi.stubGlobal('localStorage',{getItem:(k:string)=>k.endsWith(':user')?'test':null})
 if(mode==='guest')vi.stubGlobal('sessionStorage',{getItem:(k:string)=>k.endsWith(':guest')?'test':null})
 if(mode==='storage-denied')vi.stubGlobal('localStorage',{getItem:()=>{throw Error()}})
 if(mode==='malformed')location.pathname='/products/7/3'
 if(mode==='padded')location.pathname='/products/073'
 e.armDetailVisit(Promise.resolve(mode==='missing'?{}:{age_confirmation_enabled:mode==='required'?'true':'false'}),()=>mode!=='consumed-policy');await wait()
 expect(request).not.toHaveBeenCalled()
})
it.each(['pagehide','visibilitychange','storage','popstate','hashchange','delta:maintenance-required'])('discards the entire unclaimed pair on %s; no stale price on return',async name=>{
 const e=await import('../src/app/detailEntry'),sig=new AbortController().signal
 e.armDetailVisit(Promise.resolve({age_confirmation_enabled:'false'}),()=>true);await wait()
 const signals=request.mock.calls.map(x=>x[1].signal as AbortSignal)
 ;(name==='visibilitychange'?document:window).dispatchEvent(new Event(name))
 expect(signals.map(s=>s.aborted)).toEqual([true,true])
 request.mockResolvedValueOnce({id:73,price:27})
 expect((await e.readEntryProduct('73',sig)).price).toBe(27)
})
it('never converts a failed SKU read into an available SKU; explicit retry reads fresh',async()=>{
 const e=await import('../src/app/detailEntry'),signal=new AbortController().signal
 request.mockResolvedValueOnce({id:73,price:7}).mockRejectedValueOnce(Error('temporary'))
 e.armDetailVisit(Promise.resolve({age_confirmation_enabled:'false'}),()=>true);await wait()
 await e.readEntryProduct('73',signal)
 await expect(e.readEntrySkus('73',signal)).rejects.toThrow('temporary')
 expect((await e.readEntrySkus('73',signal)).required).toBe(true)
})

it('an expired window aborts untouched requests and never supplies the next visit',async()=>{
 const e=await import('../src/app/detailEntry')
 vi.useFakeTimers()
 try{
  e.armDetailVisit(Promise.resolve({age_confirmation_enabled:'false'}),()=>true)
  await Promise.resolve()
  const signals=request.mock.calls.map(x=>x[1].signal as AbortSignal)
  expect(signals).toHaveLength(2)
  await vi.advanceTimersByTimeAsync(5000)
  expect(signals.every(s=>s.aborted)).toBe(true)
  request.mockResolvedValueOnce({id:73,price:19})
  expect((await e.readEntryProduct('73',new AbortController().signal)).price).toBe(19)
 }finally{vi.useRealTimers()}
})
it('route change or cross-tab identity update while gate is pending prevents late reads',async()=>{
 const e=await import('../src/app/detailEntry'),g=held<{age_confirmation_enabled:string}>()
 e.armDetailVisit(g.promise,()=>true);window.dispatchEvent(new Event('storage'))
 g.resolve({age_confirmation_enabled:'false'});await wait()
 expect(request).not.toHaveBeenCalled()
 e.armDetailVisit(Promise.resolve({age_confirmation_enabled:'false'}),()=>true);await wait()
 location.pathname='/products/52'
 const ctrl=request.mock.calls.map(x=>x[1].signal as AbortSignal)
 request.mockResolvedValueOnce({id:52,price:9})
 expect((await e.readEntryProduct('52',new AbortController().signal)).id).toBe(52)
 expect(request.mock.calls.at(-1)?.[0]).toBe('/app/product/52')
 expect(ctrl.every(s=>s.aborted)).toBe(true)
})