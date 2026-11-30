import {test} from 'node:test'
import assert from 'node:assert/strict'
import http from 'node:http'
import {arm} from './gateway.mjs'

const shell='<html>static entry with policy</html>'
const product='<html>verified public product</html>'
const close=s=>{s.closeAllConnections();return new Promise(resolve=>s.close(resolve))}
function latch(){let resolve;const promise=new Promise(r=>{resolve=r});return {promise,resolve}}
async function localApi(t,handler){
 const api=http.createServer(handler);await new Promise(r=>api.listen(0,'127.0.0.1',r));t.after(()=>close(api))
 return 'http://127.0.0.1:'+api.address().port
}
function allowed(req,res){
 const age=req.url.includes('age-confirmation')
 res.writeHead(200,{'content-type':'application/json'})
 res.end(JSON.stringify({code:200,data:age?{age_confirmation_enabled:'false'}:{site:{age_confirmation_enabled:'false'},products:[],banners:[],categories:[]}}))
}
async function page(origin,opts={}){
 const response=await fetch(origin+'/',{signal:AbortSignal.timeout(1300),...opts})
 return {mode:response.headers.get('x-delta-lab-mode'),body:await response.text(),cache:response.headers.get('cache-control')}
}
test('slow public policy returns static entry before upstream completes, with no premature home read',{timeout:5000},async t=>{
 const reads=[],aborted=latch();let slow=true
 const origin=await localApi(t,(req,res)=>{
  reads.push(req.url)
  if(slow){res.once('close',aborted.resolve);return}
  allowed(req,res)
 })
 const a=await arm({origin,template:shell,renderHome:()=>product});t.after(()=>close(a.server))
 const response=await page(a.origin)
 assert.equal(response.body,shell);assert.equal(response.mode,'csr-fallback');assert.match(response.cache,/no-store/)
 await aborted.promise;assert.deepEqual(reads,['/api/system/config/site?view=age-confirmation'])
 slow=false;assert.equal((await page(a.origin)).body,product)
})
test('late renderer cannot replace the delivered static entry or occupy the next render forever after settling',{timeout:5000},async t=>{
 const origin=await localApi(t,allowed),started=latch(),release=latch()
 let slow=true
 const a=await arm({origin,template:shell,renderHome:async()=>{if(slow){started.resolve();await release.promise;throw Error('late failure')}return product}})
 t.after(()=>close(a.server))
 try{
  const pending=page(a.origin);await started.promise
  const response=await pending;assert.equal(response.mode,'csr-fallback');assert.equal(response.body,shell)
 }finally{slow=false;release.resolve()}
 assert.equal((await page(a.origin)).body,product)
})
test('four outstanding renders cap this listener only; timeouts do not free still-running work',{timeout:5000},async t=>{
 let reads=0,starts=0,hold=true
 const origin=await localApi(t,(req,res)=>{reads++;allowed(req,res)})
 const full=latch(),release=latch()
 const a=await arm({origin,template:shell,renderHome:async()=>{if(++starts===4)full.resolve();if(hold)await release.promise;return product}})
 const b=await arm({origin,template:shell,renderHome:()=>product})
 t.after(()=>close(a.server));t.after(()=>close(b.server))
 const inProgress=Promise.allSettled(Array.from({length:4},()=>page(a.origin)))
 try{
  await full.promise
  const before=reads, overflow=await page(a.origin);assert.equal(overflow.body,shell);assert.equal(reads,before)
  assert.equal((await page(b.origin)).body,product)
  for(const r of await inProgress){assert.equal(r.status,'fulfilled');assert.equal(r.value.body,shell)}
  const at=reads;assert.equal((await page(a.origin)).body,shell);assert.equal(reads,at)
  assert.equal(starts,4)
 }finally{hold=false;release.resolve();await inProgress}
 assert.equal((await page(a.origin)).body,product);assert.equal(starts,5)
})

test('partial bootstrap body is abandoned; a cut-off response never exposes half a catalog',{timeout:5000},async t=>{
 const aborted=latch();let renders=0,slow=true
 const origin=await localApi(t,(req,res)=>{
  if(!slow||req.url.includes('age-confirmation'))return allowed(req,res)
  res.writeHead(200,{'content-type':'application/json'});res.write('{"code":200,"data":{"products":[')
  res.once('close',aborted.resolve)
 })
 const a=await arm({origin,template:shell,renderHome:()=>{renders++;return product}})
 t.after(()=>close(a.server))
 const r=await page(a.origin);assert.equal(r.body,shell);assert.equal(r.mode,'csr-fallback');assert.equal(renders,0)
 await aborted.promise;slow=false
 assert.equal((await page(a.origin)).body,product);assert.equal(renders,1)
})
