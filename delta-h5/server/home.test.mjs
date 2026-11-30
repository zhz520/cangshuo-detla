import {test} from 'node:test'
import assert from 'node:assert/strict'
import http from 'node:http'
import {homeServer,loopbackJson} from './home.mjs'
const host='shop.example.test',shell='<html>static entry</html>',html='<html><template id="delta-home-markup">verified</template></html>'
async function fixture(t,over={}){
 const reads=[],catalog={age:'false',second:'false',price:12}
 const server=homeServer({template:shell,publicOrigin:'https://'+host,renderHome:async({bootstrap,publicOrigin})=>{assert.equal(publicOrigin,'https://'+host);return html.replace('verified',String(bootstrap.products[0].price))},
  readJson:async(path,signal)=>{reads.push(path);assert(signal instanceof AbortSignal);return ({code:200,data:path.includes('age-confirmation')?{age_confirmation_enabled:catalog.age}:{site:{age_confirmation_enabled:catalog.second},banners:[],categories:[],products:[{price:catalog.price}]}})},...over})
 await new Promise(r=>server.listen(0,'127.0.0.1',r));t.after(()=>{server.closeAllConnections();return new Promise(r=>server.close(r))})
 const request=(path='/',headers={},method='GET')=>new Promise((resolve,reject)=>{const q=http.request({hostname:'127.0.0.1',port:server.address().port,path,headers:{Host:host,...headers},method,timeout:1500},r=>{let s='';r.on('data',p=>s+=p);r.on('end',()=>resolve({body:s,status:r.statusCode,cache:r.headers['cache-control']}))});q.on('error',reject);q.on('timeout',()=>q.destroy(Error('timeout')));q.end()})
 return {request,reads,catalog}
}
test('520 production path preserves age and session gates and never serves cached prices',async t=>{
 const {request,reads,catalog}=await fixture(t)
 assert.equal((await request('/ready')).status,204);assert.equal(reads.length,0)
 for(const args of [['/?code=x'],['/api/public/bootstrap'],['/',{Host:'wrong.invalid'}],['/',{Cookie:'test=1'}],['/',{Authorization:'test'}],['/',{},'POST']])assert.equal((await request(...args)).status,418)
 assert.equal(reads.length,0)
 for(const age of ['true',null,'',false]){catalog.age=age;const at=reads.length;assert.equal((await request()).status,418);assert.equal(reads.length,at+1)}
 catalog.age='false';catalog.second='true';assert.equal((await request()).status,418);catalog.second='false'
 for(const price of [12,19]){catalog.price=price;const r=await request('/',{'X-Forwarded-Host':'other.invalid'});assert.equal(r.status,200);assert.match(r.body,new RegExp('>'+price+'<'));assert.match(r.cache,/no-store/)}
})
test('slow or unavailable public backend falls back without exposing an HTML row',async t=>{
 let aborted=false
 const {request}=await fixture(t,{readJson:async(_,signal)=>new Promise((_,no)=>signal.addEventListener('abort',()=>{aborted=true;no(Error('aborted'))},{once:true}))})
 const r=await request();assert.equal(r.status,418);assert.equal(r.body,'');assert(aborted)
})
test('concurrent readiness imports code once, never reads catalog or caches the gate',async t=>{
 let calls=0
 const {request,reads,catalog}=await fixture(t,{prepareRenderer:async()=>{calls++;await new Promise(ok=>setTimeout(ok,20))}})
 assert.deepEqual(await Promise.all([1,2,3].map(async()=> (await request('/ready')).status)),[204,204,204])
 assert.equal(calls,1);assert.deepEqual(reads,['/api/system/config/site?view=age-confirmation'])
 catalog.age='true'
 assert.equal((await request()).status,418);assert.equal(reads.length,2)
 catalog.age='false';catalog.price=28
 assert.match((await request()).body,/>28</)
})
test('closed, unknown or unhealthy policy never loads renderer on readiness',async t=>{
 for(const result of [{code:200,data:{age_confirmation_enabled:'true'}},{code:200,maintenance:true,data:{age_confirmation_enabled:'false'}},null]){
  let prepared=false
  const {request}=await fixture(t,{prepareRenderer:async()=>{prepared=true}, readJson:async()=>result})
  assert.equal((await request('/ready')).status,204);assert.equal(prepared,false)
 }
})
test('a stalled readiness probe is bounded and does not leave a live policy read',async t=>{
 let aborted=false
 const {request}=await fixture(t,{prepareRenderer:()=>assert.fail('late warmup'),
  readJson:(_,s)=>new Promise((_,reject)=>s.addEventListener('abort',()=>{aborted=true;reject(Error('cancelled'))},{once:true}))})
 assert.equal((await request('/ready')).status,204);assert.equal(aborted,true)
})
test('late render, maintenance and non-JSON responses cannot bypass static fallback',async t=>{
 const {request}=await fixture(t,{renderHome:()=>new Promise(ok=>setTimeout(()=>ok(html),400))});assert.equal((await request()).status,418)
 for(const response of [()=>({code:200,maintenance:true,data:{}}),()=>null]){const f=await fixture(t,{readJson:async()=>response()});assert.equal((await f.request()).status,418)}
})
