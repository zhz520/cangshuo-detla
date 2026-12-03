import {bannerSettings} from '../features/catalog/bannerSettings'
import {siteFont} from '../app/siteFont'
import {categoryIconSize, categoryRadiusEnabled, categoryRadiusPixels} from '../features/catalog/categoryIconSize'
import {parseDetailMedia} from '../features/catalog/detailMedia'
import type {HomeSnapshot} from './initialHome'
type Row=Record<string,unknown>
function record(v:unknown):Row{
  if(v===null||typeof v!=='object'||Array.isArray(v))throw Error('Invalid public home record')
  return v as Row
}
const fields={
  site:['site_name','site_font_family','age_confirmation_enabled','player_directory_enabled','customer_service_home_icon_visible','customer_service_mode','customer_service_external_url','notice_popup_every_visit','product_card_media'],
  banners:['id','imageUrl','title','subtitle','buttonText','linkType','linkValue'],
  categories:['id','name','icon','iconSize','iconRadiusEnabled','iconRadius','hasChildren'],
  products:['id','name','subtitle','coverImage','skuRequired','skuStartingPrice','minPrice','price','currentPrice','showSales','displaySales','salesCount','cardMedia'],
} as const
// Public browser origin supplied out-of-band by the caller, never a bootstrap field,
// request Host/Forwarded header, API upstream or process-wide mutable tenant setting.
function checkedOrigin(value:string|undefined){
  if(value===undefined)return
  const url=new URL(value)
  if(value!==url.origin || !(url.protocol==='https:' || url.protocol==='http:' && url.hostname==='127.0.0.1'))
    throw Error('Expected canonical HTTPS or IPv4 loopback HTTP public origin')
  return url.origin
}
function pick(v:unknown,kind:keyof typeof fields,origin?:string){
  const src=record(v),out:Row={}
  for(const k of fields[kind]){
    const x=Object.hasOwn(src,k)?src[k]:undefined
    if(k==='cardMedia'||k==='product_card_media'){const media=parseDetailMedia(x);if(media)out[k]=JSON.stringify(media);continue}
    if(k==='site_font_family'){if(x!==undefined)out[k]=siteFont(x);continue}
    if(k==='iconSize'){out[k]=categoryIconSize(x);continue}
    if(k==='iconRadiusEnabled'){out[k]=categoryRadiusEnabled(x);continue}
    if(k==='iconRadius'){out[k]=categoryRadiusPixels(x);continue}
    if(x===undefined||x===null)continue
    const text=typeof x==='string'&&x.length<=8192
    if(kind==='site'?!text:k==='id'?!(typeof x==='number'?Number.isSafeInteger(x)&&x>0:text&&/^[1-9]\d{0,18}$/.test(x as string)):
       ['hasChildren','skuRequired'].includes(k)?typeof x!=='boolean':
       k==='showSales'?!(typeof x==='boolean'||x===0||x===1):
       ['displaySales','salesCount'].includes(k)?!(typeof x==='number'?Number.isSafeInteger(x)&&x>=0:text&&/^\d{1,16}$/.test(x as string)):
       ['price','minPrice','skuStartingPrice','currentPrice'].includes(k)?!(Number.isFinite(x)||text&&/^\d+(?:\.\d+)?$/.test(x as string)):!text)
      throw Error('Invalid public home field: '+k)
    // Only public link fields. Do not smuggle credentials/signed queries into the document.
    if(typeof x==='string' && x && ['imageUrl','icon','coverImage','customer_service_external_url','linkValue'].includes(k)){
      if(/[\\\x00-\x1f]/.test(x)||x.startsWith('//'))throw Error('Unsupported public URL')
      const url=new URL(x,'https://relative.invalid')
      if(url.username||url.password||[...url.searchParams.keys()].some(n=>/^(?:access_token|token|code|ticket|wechat_ticket|signature|x-amz-signature)$/i.test(n)))
        throw Error('Private link cannot be serialized')
      if(x!==x.trim())throw Error('Invalid public URL whitespace')
      if(/^[a-z][a-z0-9+.-]*:/i.test(x)){
        const media=k==='imageUrl'||k==='icon'||k==='coverImage'
        if(media && !origin)throw Error('Absolute media requires trusted public origin')
        if(media && url.origin===origin){
          if(url.pathname.startsWith('//'))throw Error('Ambiguous same-origin media path')
          // Give SSR and its hydration seed the same path; shared safeImage owns avatar revisioning.
          out[k]=url.pathname+url.search+url.hash
          continue
        }
        if(url.protocol!=='https:')throw Error('Unsupported public URL scheme')
      }
    }
    out[k]=x
  }
  if(kind!=='site'&&kind!=='banners'&&(!out.id||typeof out.name!=='string'||!out.name.trim()))throw Error('Missing public item identity')
  return out
}
// Serialize a fixed DTO projection, not a store dump, API envelope or caller-supplied HTML.
export function projectHome(input:unknown,publicOrigin?:string):HomeSnapshot{
  const origin=checkedOrigin(publicOrigin),v=record(input),site={...pick(v.site,'site',origin),...bannerSettings(record(v.site))} as Row
  if(site.age_confirmation_enabled!=='false')throw Error('SSR requires explicitly disabled age policy')
  const list=(key:'banners'|'categories'|'products')=>{
    const items=v[key];if(!Array.isArray(items))throw Error('Incomplete public bootstrap')
    return items.map(item=>pick(item,key,origin))
  }
  return {site,banners:list('banners'),categories:list('categories'),products:list('products')} as HomeSnapshot
}
