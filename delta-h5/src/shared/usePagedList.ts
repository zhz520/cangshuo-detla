import { onScopeDispose,ref,shallowRef,watch } from 'vue'
// 作用域变化时中止旧页读取并清空列表；同一作用域可保留快照，等首页重读成功后替换。
export function usePagedList<T extends {id?:number|string}>(
  scope:()=>string,
  fetchPage:(page:number,signal:AbortSignal)=>Promise<T[]|{records?:T[];pages?:number|string;total?:number|string}>,
  pageSize:number,
) {
  const rows=shallowRef<T[]>([]),pending=ref(false),error=ref(''),more=ref(false)
  const currentPage=ref(1),totalPages=ref(1),total=ref(0)
  let page=1,job:AbortController|undefined

  function applyMeta(result:T[]|{records?:T[];pages?:number|string;total?:number|string},loadedPage:number,count:number){
    const rawTotal=Array.isArray(result)?0:Number(result?.total)
    const rawPages=Array.isArray(result)?0:Number(result?.pages)
    if(Number.isFinite(rawTotal)&&rawTotal>0)total.value=rawTotal
    if(Number.isFinite(rawPages)&&rawPages>0){
      totalPages.value=rawPages
    }else if(total.value>0){
      totalPages.value=Math.max(1,Math.ceil(total.value/pageSize))
    }else{
      totalPages.value=count>=pageSize?Math.max(totalPages.value,loadedPage+1):Math.max(loadedPage,1)
    }
    currentPage.value=loadedPage
    more.value=count>0 && (rawPages>0?loadedPage<rawPages:count>=pageSize)
  }

  async function load(){
    if(pending.value || !scope())return
    const target=page
    const {signal}=job=new AbortController()
    pending.value=true;error.value=''
    try{
      const result=await fetchPage(target,signal)
      if(signal.aborted)return
      const next=Array.isArray(result)?result:result?.records??[]
      const merged=new Map((target===1?[]:rows.value).map(row=>[String(row.id),row]))
      for(const item of next) if(item.id!=null)merged.set(String(item.id),item)
      rows.value=[...merged.values()]
      applyMeta(result,target,next.length)
      page=target+1
    }catch(err){if(!signal.aborted)error.value=err instanceof Error?err.message:'加载失败'}
    finally{if(!signal.aborted)pending.value=false}
  }

  async function goToPage(targetPage:number){
    if(pending.value || !scope())return
    const clamped=Math.max(1,Math.floor(targetPage))
    job?.abort()
    const {signal}=job=new AbortController()
    pending.value=true;error.value=''
    try{
      const result=await fetchPage(clamped,signal)
      if(signal.aborted)return
      const next=Array.isArray(result)?result:result?.records??[]
      rows.value=next.filter(item=>item.id!=null)
      applyMeta(result,clamped,next.length)
      page=clamped+1
      window.scrollTo?.({top:0,behavior:'smooth'})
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
    job?.abort();page=1;currentPage.value=1;totalPages.value=1;total.value=0;rows.value=[];pending.value=false;error.value='';more.value=false
    return load()
  }
  watch(scope,reload,{immediate:true,flush:'sync'})
  onScopeDispose(()=>job?.abort())
  return {rows,pending,error,more,currentPage,totalPages,total,load,goToPage,reload,refresh}
}
