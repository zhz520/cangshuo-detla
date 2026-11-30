import type { PublicPlayerVO } from './api-types'
import { getPlayers, records, type PlayerFilter } from './api'

type Snapshot = { items: PublicPlayerVO[]; next: number; done: boolean; at: number }
const saved=new Map<string,Snapshot>()
function key(filter:PlayerFilter){return JSON.stringify([filter.level??'',filter.keyword??''])}
export function snapshot(filter:PlayerFilter = {}): Snapshot {
  const state=saved.get(key(filter))
  return state && Date.now() - state.at < 45000
    ? { ...state, items: [...state.items] }
    : { items: [], next: 1, done: false, at: 0 }
}
export async function advance(current: Snapshot, signal: AbortSignal,filter:PlayerFilter = {}): Promise<Snapshot> {
  const page = current.next
  const result = await getPlayers(page, signal,filter)
  const values = records(result)
  const unique = new Map(current.items.map(value => [value.id, value]))
  values.forEach(value => { if (value.id) unique.set(value.id, value) })
  return {
    items: [...unique.values()],
    next: page + 1,
    done: values.length === 0 || (Number(result.pages) > 0 ? page >= Number(result.pages) : values.length < 12),
    at: Date.now(),
  }
}
export function preserve(state: Snapshot,filter:PlayerFilter = {}) {
  const id=key(filter)
  saved.delete(id)
  saved.set(id,{...state,items:[...state.items]})
  if(saved.size>6){const oldest=saved.keys().next();if(!oldest.done)saved.delete(oldest.value)}
}
