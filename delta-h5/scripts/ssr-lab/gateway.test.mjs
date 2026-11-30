import test from 'node:test'
import assert from 'node:assert/strict'
import http from 'node:http'
import {arm} from './gateway.mjs'
test('lab SSR: fixed public reads, no-store, fresh price, explicit gates; no forward of credentials',async()=>{
 let age='false',second='false',price=12.34,maintenance=false,bad=false
 const reads=[]
 const api=http.createServer((req,res)=>{
  reads.push({url:req.url,auth:!!req.headers.authorization,cookie:!!req.headers.cookie})
  const policy=req.url==='/api/system/config/site?view=age-confirmation'
  if(!policy && req.url!=='/api/public/bootstrap'){res.writeHead(200);return res.end('static-path')}
  res.writeHead(maintenance&&!policy?503:200,{'content-type':'application/json'})
  res.end(bad?'not-json':JSON.stringify(maintenance&&!policy?{code:503,maintenance:true}:{code:200,data:policy?{age_confirmation_enabled:age}:{site:{age_confirmation_enabled:second},products:[{id:17,price}],categories:[],banners:[]}}))
 }); await new Promise(r=>api.listen(0,'127.0.0.1',r))
 const template='<html>csr only</html>', origin='http://127.0.0.1:'+api.address().port
 const a=await arm({origin,template,renderHome:async({bootstrap})=>'<html>visible '+bootstrap.products[0].price+'</html>'})
 try{
  const read=async(path='/',opts={})=>{const r=await fetch(a.origin+path,{redirect:'error',...opts});return {status:r.status,mode:r.headers.get('x-delta-lab-mode'),body:await r.text(),cache:r.headers.get('cache-control')}}
  let v=await read();assert.equal(v.mode,'ssr');assert.match(v.cache,/no-store/);assert.match(v.body,/12\.34/)
  price=18.73; v=await read();assert.match(v.body,/18\.73/);assert.equal(reads.length,4)
  for(const value of ['true',null,'',true,false]){
   age=value;const at=reads.length;v=await read();assert.equal(v.body,template);assert.equal(reads.length,at+1)
  }
  age='false'; second='true';assert.equal((await read()).body,template);second='false'
  bad=true;assert.equal((await read()).mode,'csr-fallback');bad=false
  maintenance=true;assert.equal((await read()).body,template);maintenance=false
  for(const headers of [{cookie:'lab-session=present'},{Authorization:'local-test'},{Forwarded:'for=local'},{'X-Forwarded-Host':'untrusted.invalid'}]){
   const at=reads.length;assert.equal((await read('/',{headers})).mode,'csr');assert.equal(reads.length,at)
  }
  const at=reads.length;assert.equal((await read('/',{method:'POST'})).status,405);assert.equal((await read('//example.invalid')).status,400);assert.equal(reads.length,at)
  assert.equal((await read('/?code=local-test')).body,'static-path');assert.equal((await read('/products/17')).body,'static-path')
  assert(reads.every(x=>!x.auth&&!x.cookie))
 }finally{a.server.closeAllConnections();await new Promise(r=>a.server.close(r));api.closeAllConnections();await new Promise(r=>api.close(r))}
})
test('anonymous SSR receives its bound listener origin, not the shared upstream',async t=>{
 const api=http.createServer((req,res)=>{
  const data=req.url.includes('age-confirmation')?{age_confirmation_enabled:'false'}:{site:{age_confirmation_enabled:'false'},products:[],categories:[],banners:[]}
  res.writeHead(200,{'content-type':'application/json'});res.end(JSON.stringify({code:200,data}))
 })
 await new Promise(r=>api.listen(0,'127.0.0.1',r))
 const close=s=>{s.closeAllConnections();return new Promise(r=>s.close(r))}
 t.after(()=>close(api))
 const origin='http://127.0.0.1:'+api.address().port, endpoints=[]
 for(let i=0;i<2;i++){
  const a=await arm({origin,template:'<html>CSR</html>',renderHome:({publicOrigin})=>'<html>'+publicOrigin+'</html>'})
  t.after(()=>close(a.server));endpoints.push(a.origin)
  const r=await fetch(a.origin+'/');assert.equal(r.headers.get('x-delta-lab-mode'),'ssr');assert.equal(await r.text(),'<html>'+a.origin+'</html>')
 }
 assert.equal(new Set([origin,...endpoints]).size,3)
})
