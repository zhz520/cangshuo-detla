import {test} from 'node:test'
import assert from 'node:assert/strict'
import http from 'node:http'
import {arm} from './gateway.mjs'
import {prioritizeAdmission} from './admission-discovery.mjs'
test('lab gateway opts in only on successfully admitted anonymous SSR, not plain CSR or a string flag',async()=>{
 const html='<html lang="zh-CN" data-home-ssr><head><script src="/entry.js"></script><link rel="stylesheet" crossorigin href="/assets/home-ok.css"></head><body><script src="/ssr-home-admit.js"></script></body></html>', template='<html>csr</html>'
 let age='false'
 const api=http.createServer((req,res)=>{res.setHeader('content-type','application/json');res.end(JSON.stringify({code:200,data:req.url.includes('age-confirmation')?{age_confirmation_enabled:age}:{site:{age_confirmation_enabled:age},categories:[],banners:[],products:[]}}))})
 await new Promise(r=>api.listen(0,'127.0.0.1',r))
 try{for(const flag of [false,'true',true]){
  const a=await arm({origin:'http://127.0.0.1:'+api.address().port,template,renderHome:async()=>html,prioritizeHomeAssets:flag})
  try{
   age='false';assert.equal(await(await fetch(a.origin)).text(),flag===true?prioritizeAdmission(html):html)
   assert.equal(await(await fetch(a.origin,{headers:{Cookie:'public-test=1'}})).text(),template)
   age='true';assert.equal(await(await fetch(a.origin)).text(),template)
  }finally{a.server.closeAllConnections();await new Promise(r=>a.server.close(r))}
 }}finally{api.closeAllConnections();await new Promise(r=>api.close(r))}
})
