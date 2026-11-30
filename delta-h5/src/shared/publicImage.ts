import { request,type Role } from '../integrations/http'
import { imageUpload } from './imageUpload'

export async function uploadPublicImage(role:Role,token:string,file:File,signal?:AbortSignal) {
  const result = await request<string>('/common/file/upload',{role,token,method:'POST',body:imageUpload(file),signal})
  if (!isLocalImage(result)) throw new Error('未取得有效的站内图片地址')
  return result
}
export function isLocalImage(value:unknown): value is string {
  return typeof value==='string' && /^\/file\/[a-zA-Z0-9/_\-.]+$/.test(value) && !value.includes('..')
}
function listed(raw:unknown):string[] {
  if (typeof raw==='string' && raw.trim().startsWith('[')) {
    try { raw=JSON.parse(raw) } catch { return [] }
  }
  return (Array.isArray(raw)?raw:typeof raw==='string'?raw.split(','):[]).filter((v):v is string=>typeof v==='string').map(v=>v.trim())
}
export function imageList(raw:unknown) { return listed(raw).filter(isLocalImage).slice(0,9) }
/** ProductService normalizes up to 12 local or HTTPS media URLs. Private uploads remain local only. */
export function productGallery(raw:unknown) {
  return [...new Set(listed(raw).filter(value=>{
    if(value.length>512||/[\s\\]/.test(value))return false
    if(isLocalImage(value))return !value.startsWith('/file//')
    if(!/^https:\/\//i.test(value))return false
    try{const u=new URL(value);return !!u.hostname&&!u.username&&!u.password}catch{return false}
  }))].slice(0,12)
}
