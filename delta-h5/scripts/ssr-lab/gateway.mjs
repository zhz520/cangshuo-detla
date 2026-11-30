// Diagnostic on loopback only. Never route a request using a supplied tenant/Host or credentials.
import {prioritizeAdmission} from './admission-discovery.mjs'
import http from 'node:http'
import {createHash} from 'node:crypto'
import {readFile} from 'node:fs/promises'
import {pathToFileURL} from 'node:url'
import {dirname,resolve} from 'node:path'
import {gzipSync} from 'node:zlib'
import {performance} from 'node:perf_hooks'
const local=s=>{const u=new URL(s);if(!/^http:\/\/127\.0\.0\.1:[1-9]\d{0,4}$/.test(s)||u.origin!==s)throw Error('Expected fixed IPv4 loopback origin');return u}
const readAge='/api/system/config/site?view=age-confirmation', readHome='/api/public/bootstrap'
export async function publicJson(origin,path,signal) {
  if(![readAge,readHome].includes(path))throw Error('Not a public home read')
  const r=await fetch(new URL(path,local(origin)),{headers:{accept:'application/json'},signal,redirect:'error',credentials:'omit',cache:'no-store'})
  if(!r.ok||!(r.headers.get('content-type')||'').includes('application/json')){await r.body?.cancel();throw Error('Public API unavailable')}
  const reader=r.body.getReader(),parts=[];let total=0
  try { for(;;){const {value,done}=await reader.read();if(done)break;total+=value.length;if(total>512*1024){await reader.cancel();throw Error('Public response too large')}parts.push(value)} }finally{reader.releaseLock()}
  const e=JSON.parse(Buffer.concat(parts).toString('utf8'))
  if(e.code!==200||e.maintenance===true||!e.data||typeof e.data!=='object')throw Error('Public response declined')
  return e.data
}
export async function eligibleHome({origin,signal}) {
  const p=await publicJson(origin,readAge,signal)
  if(p.age_confirmation_enabled!=='false')return null
  const b=await publicJson(origin,readHome,signal)
  if(b.site?.age_confirmation_enabled!=='false'||!Array.isArray(b.products)||!Array.isArray(b.categories)||!Array.isArray(b.banners))return null
  return b
}
const HOME_BUDGET_MS=240, HOME_SLOTS=4 // per loopback listener; no production defaults
export async function arm({origin,template,renderHome,manifestSHA,prioritizeHomeAssets=false}) {
 const up=local(origin);let listener,inFlight=0
 const server=http.createServer(async(req,res)=>{
  const method=req.method, target=req.url||'';
  const empty=(n)=>{res.writeHead(n,{'Cache-Control':'no-store'});res.end()}
  if(!listener||req.headers.host!==listener.host)return empty(421)
  if(!['GET','HEAD'].includes(method))return empty(405)
  if(!target.startsWith('/')||target.startsWith('//')||/[\\\r\n]/.test(target))return empty(400)
  if(target==='/'&&method==='GET'){
   let mode='csr',body=template
   const start=performance.now()
   if(renderHome && !req.headers.authorization && !req.headers.cookie && !req.headers['x-forwarded-host'] &&
      !req.headers.forwarded && (!req.headers['sec-fetch-dest']||req.headers['sec-fetch-dest']==='document') &&
      inFlight < HOME_SLOTS){
    inFlight++
    const ctrl=new AbortController()
    let cancel
    const deadline=new Promise(resolve=>{cancel=()=>{ctrl.abort();resolve(null)}})
    const timer=setTimeout(cancel,HOME_BUDGET_MS)
    res.once('close',cancel)
    // Hold the slot until the read/render actually settles, even if the client has left.
    // No queue and no shared promises, HTML, policy decisions or product data.
    const job=(async()=>{
     const data=await eligibleHome({origin,signal:ctrl.signal})
     if(!data || ctrl.signal.aborted)return null
     const html=await renderHome({template,bootstrap:data,publicOrigin:listener.origin,signal:ctrl.signal})
     if(typeof html!=='string'||!html.includes('</html>'))throw Error('Invalid SSR result')
     return prioritizeHomeAssets===true?prioritizeAdmission(html):html
    })().finally(()=>{inFlight--})
    try{
     const html=await Promise.race([job,deadline])
     if(ctrl.signal.aborted || performance.now()-start>=HOME_BUDGET_MS)mode='csr-fallback'
     else if(html!==null){body=html;mode='ssr'}
    }catch{mode='csr-fallback'}
    finally{clearTimeout(timer);res.off('close',cancel)}
   }
   if(res.destroyed)return
   // Both arms use the same HTML transport; JavaScript/CSS use the same Nginx below.
   const gz=(req.headers['accept-encoding']||'').split(',').some(v=>/^gzip\s*(?:;\s*q=(?!0(?:\.0*)?\s*$)\d(?:\.\d+)?)?$/i.test(v.trim()))
   const bytes=gz?gzipSync(Buffer.from(body),{level:5}):Buffer.from(body)
   res.writeHead(200,{'Content-Type':'text/html; charset=utf-8','Content-Length':bytes.length,'Cache-Control':'private, no-store','Vary':'Accept-Encoding, Cookie, Authorization','Referrer-Policy':'strict-origin-when-cross-origin','X-Content-Type-Options':'nosniff','X-Delta-Lab-Mode':mode,...(manifestSHA?{'X-Probe-Manifest-SHA256':manifestSHA}:{}),'Server-Timing':'page;dur='+(performance.now()-start).toFixed(1),...(gz?{'Content-Encoding':'gzip'}:{})});return res.end(bytes)
  }
  // Fixed read-only QA upstream, never forward cookies, authorization, client Host or Forwarded.
  const next=http.request({hostname:up.hostname,port:up.port,path:target,method,headers:{accept:req.headers.accept||'*/*','accept-encoding':req.headers['accept-encoding']||'identity'}},r=>{
   const h={...r.headers};for(const key of ['connection','transfer-encoding','keep-alive','set-cookie'])delete h[key]
   res.writeHead(r.statusCode,h);r.on('error',()=>res.destroy());r.pipe(res)
  });next.setTimeout(15000,()=>next.destroy());next.on('error',()=>{if(!res.headersSent&&!res.destroyed)empty(502);else res.destroy()});res.once('close',()=>next.destroy());next.end()
 })
 await new Promise((ok,no)=>{server.once('error',no);server.listen(0,'127.0.0.1',ok)})
 listener=new URL('http://127.0.0.1:'+server.address().port); return {server,origin:listener.origin}
}
if(process.argv[1] && pathToFileURL(resolve(process.argv[1])).href===import.meta.url){
 const cfg=JSON.parse(await readFile(process.argv[2],'utf8'));const {renderHome}=await import(pathToFileURL(resolve(cfg.renderer)).href)
 const h=b=>createHash('sha256').update(b).digest('hex'),arms=[]
 for(const [i,c] of cfg.arms.entries()){
  const seal=await readFile(resolve(dirname(process.argv[2]),(i?'candidate':'baseline')+'-seal.json'))
  const m=JSON.parse(seal.toString('utf8')),template=await readFile(c.index,'utf8')
  if(h(template)!==m.client.files['index.html']||m.schema!=='blind-ssr-seal/1')throw Error('Source template does not match sealed payload')
  for(const s of m.server){for(const [k,v] of Object.entries(s.files)){
   const p=resolve(s.root).endsWith(k)&&Object.keys(s.files).length===1&&s.root.endsWith('.mjs')?s.root:resolve(s.root,k)
   if(h(await readFile(p))!==v)throw Error('Server code drift')
  }}
  arms.push(await arm({origin:c.origin,template,renderHome:i===1?renderHome:null,manifestSHA:h(seal),prioritizeHomeAssets:c.prioritizeHomeAssets===true}))
 }
 console.log(JSON.stringify(arms.map(a=>a.origin)))
 const close=()=>{for(const {server} of arms){server.closeAllConnections();server.close()}};process.on('SIGTERM',close);process.on('SIGINT',close)
}
