import {test} from 'node:test'
import assert from 'node:assert/strict'
import http from 'node:http'
import {loopbackJson} from './home.mjs'

const policy='/api/system/config/site?view=age-confirmation'
async function upstream(t,respond){
 const server=http.createServer(respond)
 await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve))
 t.after(()=>{server.closeAllConnections();return new Promise(resolve=>server.close(resolve))})
 return (path=policy,signal=AbortSignal.timeout(1000))=>loopbackJson(path,signal,server.address().port)
}

test('reads only exact loopback public paths, without cookies, credentials or redirects',async t=>{
 const hits=[]
 const json=await upstream(t,(req,res)=>{
  hits.push(req.url);assert.equal(req.method,'GET');assert.equal(req.headers.cookie,undefined)
  assert.equal(req.headers.authorization,undefined);assert.equal(req.headers['accept-encoding'],'identity')
  if(req.url!==policy){res.writeHead(302,{Location:'/unrelated'});return res.end()}
  res.writeHead(200,{'content-type':'application/json; charset=utf-8'});res.end('{"code":200}')
 })
 assert.deepEqual(await json(),{code:200})
 await assert.rejects(json('/elsewhere'));await assert.rejects(json('/api/public/bootstrap'))
 assert.deepEqual(hits,[policy,'/api/public/bootstrap'])
})

test('reads reject invalid type, encoding, JSON, incomplete and oversized bodies',async t=>{
 let mode=''
 const json=await upstream(t,(_req,res)=>{
  if(mode==='text'){res.writeHead(200,{'content-type':'text/plain'});return res.end('{}')}
  if(mode==='encoded'){res.writeHead(200,{'content-type':'application/json','content-encoding':'gzip'});return res.end('{}')}
  if(mode==='declared-large'){res.writeHead(200,{'content-type':'application/json','content-length':524289});res.flushHeaders();return}
  res.writeHead(200,{'content-type':'application/json'})
  if(mode==='cut'){res.write('{"v":');setImmediate(()=>res.destroy());return}
  if(mode==='stream-large'){res.write(Buffer.alloc(512*1024,32));return res.end('{}')}
  res.end('bad-json')
 })
 for(mode of ['text','encoded','declared-large','cut','stream-large','malformed'])await assert.rejects(json())
})

test('aborting while reading a slow body closes the upstream socket',async t=>{
 let started,closed
 const bodyStarted=new Promise(ok=>{started=ok}),bodyClosed=new Promise(ok=>{closed=ok})
 const json=await upstream(t,(_req,res)=>{
  res.on('close',closed);res.writeHead(200,{'content-type':'application/json'});res.write('{');started()
 })
 const ctl=new AbortController(),result=json(policy,ctl.signal)
 await bodyStarted;ctl.abort();await assert.rejects(result)
 await Promise.race([bodyClosed,new Promise((_,no)=>{const t=setTimeout(()=>no(Error('upstream did not close')),1000);t.unref()})])
})
