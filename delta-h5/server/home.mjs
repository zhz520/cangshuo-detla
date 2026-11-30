// Internal renderer: only public policy and catalog reads through this container's own Nginx.
// An internal 418 tells Nginx to serve the original, policy-aware static entry.
import http from 'node:http'
import {performance} from 'node:perf_hooks'
import {readFile} from 'node:fs/promises'
import {pathToFileURL} from 'node:url'
import {resolve,join} from 'node:path'
import {prioritizeAdmission} from './admission-discovery.mjs'

// Native HTTP avoids loading a second HTTP stack in this memory-limited process.
const policyPath='/api/system/config/site?view=age-confirmation'
const bootstrapPath='/api/public/bootstrap'
const maxBytes=512*1024
export async function loopbackJson(path,signal,port=80){
 if(path!==policyPath && path!==bootstrapPath)throw Error('unknown public endpoint')
 const reply=await new Promise((resolve,reject)=>{
  http.get({host:'127.0.0.1',port,path,signal,headers:{accept:'application/json','accept-encoding':'identity'}},resolve).on('error',reject)
 })
 try{
  if(reply.statusCode!==200 || !/^application\/json(?:\s*;|$)/i.test(reply.headers['content-type']||'') ||
     (reply.headers['content-encoding'] && reply.headers['content-encoding']!=='identity') ||
     Number(reply.headers['content-length'])>maxBytes)throw Error('public response unavailable')
  const parts=[];let size=0
  for await(const part of reply){
   size+=part.length
   if(size>maxBytes)throw Error('oversized public response')
   parts.push(part)
  }
  return JSON.parse(Buffer.concat(parts,size).toString('utf8'))
 }finally{if(!reply.complete)reply.destroy()}
}
export async function readCatalog(readJson,signal){
 async function data(path){
  const j=await readJson(path,signal)
  if(j?.code!==200||j.maintenance===true||!j.data)throw Error('public read refused')
  return j.data
 }
 const age=await data(policyPath)
 if(age.age_confirmation_enabled!=='false')return null
 const b=await data(bootstrapPath)
 return b.site?.age_confirmation_enabled==='false'&&['categories','banners','products'].every(k=>Array.isArray(b[k]))?b:null
}

export function homeServer({publicOrigin,renderHome,template,readJson=loopbackJson,prepareRenderer}){
 const publicUrl=new URL(publicOrigin)
 if(publicUrl.origin!==publicOrigin||publicUrl.protocol!=='https:')throw Error('expected configured HTTPS origin')
 let active=0
 // Only executable modules are warmed, once per process. Never use readiness
 // to cache permission, fetch the catalog, or generate reusable customer HTML.
 let preparation
 async function prepareOnce(){
  const ctrl=new AbortController()
  let timer
  const deadline=new Promise(resolve=>{timer=setTimeout(()=>{ctrl.abort();resolve()},650)})
  const job=async()=>{
   const p=await readJson(policyPath,ctrl.signal)
   if(!ctrl.signal.aborted && p?.code===200 && p.maintenance!==true && p.data?.age_confirmation_enabled==='false')
    await prepareRenderer()
  }
  try{await Promise.race([job(),deadline])}catch{/* Static entry remains available. */}
  finally{clearTimeout(timer);ctrl.abort()}
 }
 return http.createServer(async(q,r)=>{
  const send=(status,html='')=>{if(r.destroyed)return;r.writeHead(status,{'Cache-Control':'private, no-store','Content-Type':'text/html; charset=utf-8','Vary':'Cookie, Authorization, Accept-Encoding','X-Content-Type-Options':'nosniff'});r.end(html)}
  if(q.url==='/ready'&&q.method==='GET'){
   if(prepareRenderer)await (preparation??=prepareOnce())
   return send(204)
  }
  if(q.url!=='/'||q.method!=='GET'||q.headers.host!==publicUrl.host||q.headers.authorization||q.headers.cookie||active>=4)return send(418)
  const start=performance.now(),ctrl=new AbortController()
  let cancel;const deadline=new Promise(ok=>{cancel=()=>{ctrl.abort();ok(null)}})
  const timer=setTimeout(cancel,240);r.once('close',cancel);active++
  const job=(async()=>{
   const snapshot=await readCatalog(readJson,ctrl.signal)
   if(!snapshot||ctrl.signal.aborted)return null
   const html=await renderHome({template,bootstrap:snapshot,publicOrigin,signal:ctrl.signal})
   if(typeof html!=='string'||!html.includes('id="delta-home-markup"')||ctrl.signal.aborted)return null
   return prioritizeAdmission(html)
  })().finally(()=>{active--})
  try{const html=await Promise.race([job,deadline]);if(!html||ctrl.signal.aborted||performance.now()-start>=240)send(418);else send(200,html)}
  catch{send(418)}finally{clearTimeout(timer);r.off('close',cancel)}
 })
}
if(process.argv[1]&&import.meta.url===pathToFileURL(resolve(process.argv[1])).href){
 const dir='/opt/delta/h5-ssr', origin=(await readFile(join(dir,'public-origin'),'utf8')).trim()
 const entry=pathToFileURL(join(dir,'dist-ssr/entry-server.mjs')).href
 // Leave the Vue renderer unloaded when site policy requires the age gate.
 const renderHome=async options=>(await import(entry)).renderHome(options)
 const prepareRenderer=async()=>(await import(entry)).prepareRenderer()
 const template=await readFile('/usr/share/nginx/html/index.html','utf8')
 const server=homeServer({publicOrigin:origin,renderHome,template,prepareRenderer})
 server.listen(3076,'127.0.0.1')
}
