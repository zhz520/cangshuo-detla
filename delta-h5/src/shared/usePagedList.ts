import { onScopeDispose,ref,shallowRef,watch } from 'vue'
// 作用域变化时中止旧页读取并清空列表；同一作用域可保留快照，等首页重读成功后替换。
export function usePagedList<T extends {id?:number|string}>(
  scope:()=>string,
  fetchPage:(page:number,signal:AbortSignal)=>Promise<T[]|{records?:T[];pages?:number|string}>,
  pageSize:number,
) {
  const rows=shallowRef<T[]>([]),pending=ref(false),error=ref(''),more=ref(false)
  let page=1,job:AbortController|undefined
  async function load(){
    if(pending.value || !scope())return
    const {signal}=job=new AbortController()
    pending.value=true;error.value=''
    try{
      const result=await fetchPage(page,signal)
      if(signal.aborted)return
      const next=Array.isArray(result)?result:result?.records??[]
      const merged=new Map((page===1?[]:rows.value).map(row=>[String(row.id),row]))
      for(const item of next) if(item.id!=null)merged.set(String(item.id),item)
      rows.value=[...merged.values()]
      const limit=Array.isArray(result)?0:Number(result?.pages)
      more.value=next.length>0 && (limit>0?page<limit:next.length>=pageSize)
      page++
    }catch(err){if(!signal.aborted)error.value=err instanceof Error?err.message:'加载失败'}
    finally{if(!signal.aborted)pending.value=false}
  }
  // Only refresh within the same scope. Keep its snapshot until page one succeeds;
  // a failed refresh leaves the cursor on page one for the ordinary retry action.
  function refresh(){
    if(pending.value || !scope())return
    page=1;more.value=false
    return load()
  }
  function reload(){
    job?.abort();page=1;rows.value=[];pending.value=false;error.value='';more.value=false
    return load()
  }
  watch(scope,reload,{immediate:true,flush:'sync'})
  onScopeDispose(()=>job?.abort())
  return {rows,pending,error,more,load,reload,refresh}
}
