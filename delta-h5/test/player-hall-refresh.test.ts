import {effectScope, ref} from 'vue'
import {expect, it} from 'vitest'
import {usePagedList} from '../src/shared/usePagedList'

type Page={records:{id:number}[];pages:number}
function fixture(){
  const scope=ref('player-one:category-all'), lifecycle=effectScope()
  const calls:{page:number;signal:AbortSignal;ok:(ids:number[],pages?:number)=>void;fail:()=>void}[]=[]
  const list=lifecycle.run(()=>usePagedList<{id:number}>(()=>scope.value,(page,signal)=>
    new Promise<Page>((resolve,reject)=>calls.push({page,signal,
      ok:(ids,pages=1)=>resolve({records:ids.map(id=>({id})),pages}),
      fail:()=>reject(new Error('暂时不可用'))})),20))!
  return {scope,lifecycle,calls,list,ids:()=>list.rows.value.map(row=>row.id)}
}

it('refreshes page one once, retains all rows on failure, then replaces instead of appending on retry',async()=>{
  const {calls,list,ids,lifecycle}=fixture()
  try{
    calls[0].ok([1],2);await Promise.resolve()
    const next=list.load();calls[1].ok([2],2);await next
    const refresh=list.refresh()
    void list.refresh();void list.load()
    expect(calls.map(c=>c.page)).toEqual([1,2,1])
    expect(ids()).toEqual([1,2])
    calls[2].fail();await refresh
    expect(list.error.value).toBe('暂时不可用')
    expect(list.pending.value).toBe(false)
    expect(ids()).toEqual([1,2])
    const retry=list.load();calls[3].ok([3],2);await retry
    expect(ids()).toEqual([3])
    const more=list.load();calls[4].ok([4],2);await more
    expect(ids()).toEqual([3,4])
    expect(calls.map(c=>c.page)).toEqual([1,2,1,1,2])
  }finally{lifecycle.stop()}
})

it('drops old credentials/filter results even if the aborted refresh resolves late',async()=>{
  const {scope,calls,list,ids,lifecycle}=fixture()
  try{
    calls[0].ok([11]);await Promise.resolve()
    const stale=list.refresh()
    scope.value='player-two:category-7'
    expect(calls[1].signal.aborted).toBe(true)
    expect(ids()).toEqual([])
    calls[2].ok([22]);await Promise.resolve()
    calls[1].ok([11]);await stale
    expect(ids()).toEqual([22])
    scope.value=''
    await list.refresh()
    expect(ids()).toEqual([])
    expect(calls).toHaveLength(3)
  }finally{lifecycle.stop()}
})

it('an accept-triggered reload wins over an older manual refresh, including an empty hall',async()=>{
  const {calls,list,ids,lifecycle}=fixture()
  try{
    calls[0].ok([31]);await Promise.resolve()
    const refresh=list.refresh()
    const afterAccept=list.reload()
    expect(calls[1].signal.aborted).toBe(true)
    calls[2].ok([]);await afterAccept
    calls[1].ok([31]);await refresh
    expect(ids()).toEqual([])
    expect(list.more.value).toBe(false)
    expect(list.error.value).toBe('')
  }finally{lifecycle.stop()}
})
