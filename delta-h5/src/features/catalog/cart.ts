// Tab-local purchase intentions only. Never cache prices, checkout forms or credentials.
import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { positiveId } from '../../integrations/http'
import { safeImage } from '../../shared/media'
export interface CartLine { product:string; sku:string; player:string; title:string; spec:string; qty?:number; cover?:string }
export const cartKey=(line:Pick<CartLine,'product'|'sku'|'player'>)=>[line.product,line.sku,line.player].join(':')
const valid=(v:unknown)=>typeof v==='string' && /^[1-9]\d{0,18}$/.test(v)
const clampQty=(v:unknown)=>typeof v==='number' && Number.isSafeInteger(v) ? Math.max(1,Math.min(99,v)) : 1
const safeCover=(v:unknown)=>typeof v==='string' && v.length<=300 && !/[?#]/.test(v) ? safeImage(v) : ''
function safe(v:unknown):v is CartLine{
  if(!v||typeof v!=='object')return false
  const l=v as CartLine
  return valid(l.product)&&(l.player===''||valid(l.player))&&(l.sku===''||valid(l.sku))&&typeof l.title==='string'&&typeof l.spec==='string'
}
// Explicit projection at every storage boundary: extra fields (prices, tokens, form data) are not cart data.
function intention(l:CartLine):CartLine{
  return {product:l.product,sku:l.sku,player:l.player,title:l.title.slice(0,120),spec:l.spec.slice(0,120),qty:clampQty(l.qty),cover:safeCover(l.cover)}
}
export const useCart=defineStore('purchase-intentions',()=>{
  const scope=ref(''),rows=ref<CartLine[]>([])
  const totalCount=computed(()=>rows.value.reduce((sum,row)=>sum+clampQty(row.qty),0))
  function activate(owner:string){
    const next=owner==='guest'?'guest':owner?'u:'+positiveId(owner):''
    if(next===scope.value)return
    scope.value=next;rows.value=[]
    if(!next)return
    try{const data:unknown=JSON.parse(sessionStorage.getItem('delta-h5:cart:'+next)||'[]')
      if(Array.isArray(data)){
        rows.value=data.filter(safe).slice(0,50).map(intention)
        save()
      }
    }catch{/* Storage is optional. */}
  }
  function save(){if(scope.value)try{sessionStorage.setItem('delta-h5:cart:'+scope.value,JSON.stringify(rows.value.filter(safe).map(intention)))}catch{}}
  function add(l:CartLine){
    if(!scope.value||!safe(l)||rows.value.length>=50||rows.value.some(x=>cartKey(x)===cartKey(l)))return false
    rows.value.push(intention(l));save();return true
  }
  function setQty(key:string,qty:number){
    const target=rows.value.find(x=>cartKey(x)===key)
    if(!target)return
    target.qty=clampQty(qty);save()
  }
  function remove(key:string){rows.value=rows.value.filter(x=>cartKey(x)!==key);save()}
  function removeOnConfirmation(owner:string,key:string,quantity:number){
    activate(owner)
    const active=scope.value, row=rows.value.find(x=>cartKey(x)===key)
    return ()=>{
      if(active && scope.value===active && row && rows.value.includes(row) && clampQty(row.qty)===quantity)remove(key)
    }
  }
  function clear(){rows.value=[];save()}
  return {scope,rows,totalCount,activate,add,setQty,remove,removeOnConfirmation,clear}
})
