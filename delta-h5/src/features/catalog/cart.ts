// Tab-local purchase intentions only. Never cache prices, checkout forms or credentials.
import { ref } from 'vue'
import { defineStore } from 'pinia'
import { positiveId } from '../../integrations/http'
export interface CartLine { product:string; sku:string; player:string; title:string; spec:string }
export const cartKey=(line:Pick<CartLine,'product'|'sku'|'player'>)=>[line.product,line.sku,line.player].join(':')
const valid=(v:unknown)=>typeof v==='string' && /^[1-9]\d{0,18}$/.test(v)
function safe(v:unknown):v is CartLine{
  if(!v||typeof v!=='object')return false
  const l=v as CartLine
  return valid(l.product)&&(l.player===''||valid(l.player))&&(l.sku===''||valid(l.sku))&&typeof l.title==='string'&&typeof l.spec==='string'
}
export const useCart=defineStore('purchase-intentions',()=>{
  const scope=ref(''),rows=ref<CartLine[]>([])
  function activate(owner:string){
    const next=owner==='guest'?'guest':owner?'u:'+positiveId(owner):''
    if(next===scope.value)return
    scope.value=next;rows.value=[]
    if(!next)return
    try{const data:unknown=JSON.parse(sessionStorage.getItem('delta-h5:cart:'+next)||'[]')
      if(Array.isArray(data))rows.value=data.filter(safe).slice(0,50)
    }catch{/* Storage is optional. */}
  }
  function save(){if(scope.value)try{sessionStorage.setItem('delta-h5:cart:'+scope.value,JSON.stringify(rows.value))}catch{}}
  function add(l:CartLine){
    if(!scope.value||!safe(l)||rows.value.length>=50||rows.value.some(x=>cartKey(x)===cartKey(l)))return false
    rows.value.push({...l,title:l.title.slice(0,120),spec:l.spec.slice(0,120)});save();return true
  }
  function remove(key:string){rows.value=rows.value.filter(x=>cartKey(x)!==key);save()}
  return {scope,rows,activate,add,remove}
})
