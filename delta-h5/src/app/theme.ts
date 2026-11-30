import { computed,ref } from 'vue'
import { request } from '../integrations/http'

type Theme='default'|'dark'|'neumorphism'
type UserTheme='default'|'dark'
interface Policy { id?:string; userSwitchEnabled?:string; userThemeOptions?:string }
const defaultTheme=ref<Theme>()
const options=ref<UserTheme[]>([])
const selection=ref<UserTheme | ''>('')
const selected=computed(()=>selection.value || defaultTheme.value)
const preference=()=> 'delta-h5:theme:'+location.host
const known=(id:unknown):id is Theme=>id==='default'||id==='dark'||id==='neumorphism'
const selectable=(id:unknown):id is UserTheme=>id==='default'||id==='dark'
let pending:Promise<void>|undefined
let checked=0
function paint() {
  if(!selected.value)return
  document.documentElement.dataset.theme=selected.value
  const meta=document.querySelector('meta[name="theme-color"]')
  if(meta)meta.setAttribute('content',selected.value==='dark'?'#111113':selected.value==='neumorphism'?'#e8edf5':'#F5F5F6')
  // Bootstrap may restore a colour, never the ability to choose a theme.
  try{localStorage.setItem('delta-h5:paint:'+location.host,JSON.stringify({id:selected.value,until:checked+86400000}))}catch{}
}
function restorePreference(){
  let cached:string|null=null
  try{
    cached=localStorage.getItem(preference())
    if(cached&&(!selectable(cached)||!options.value.includes(cached))) localStorage.removeItem(preference())
  }catch{}
  selection.value=selectable(cached)&&options.value.includes(cached)?cached:''
}
export function themeStorageChanged(event:StorageEvent){
  if((event.key!==null&&event.key!==preference())||!defaultTheme.value)return
  restorePreference();paint()
}
export function refreshTheme(force=false){
  if(pending)return pending
  if(!force&&Date.now()-checked<60000)return Promise.resolve()
  return pending=request<Policy>('/system/config/theme').then(data=>{
    defaultTheme.value=known(data?.id)?data.id:'default'
    const enabled=data?.userSwitchEnabled==='true'
    options.value=enabled?[...new Set((data.userThemeOptions??'').split(',').map(x=>x.trim()).filter(selectable))]:[]
    restorePreference()
    checked=Date.now();paint()
  }).catch(()=>{ /* System preference on cold failure, last verified policy on transient failures. */ })
    .finally(()=>{pending=undefined})
}
export function useTheme(){
  return { options:computed(()=>options.value),selection:computed(()=>selection.value),refreshTheme, set(value:string){
    if(value!=='' && (!selectable(value)||!options.value.includes(value)))return
    selection.value=value
    try{
      if(value)localStorage.setItem(preference(),value)
      else localStorage.removeItem(preference())
    }catch{}
    paint()
  }}
}
