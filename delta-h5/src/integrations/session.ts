import { defineStore } from 'pinia'
import { computed,ref } from 'vue'
import type { Role } from './http'

const key = (role: Role) => `delta-h5:session:${location.host}:${role}`
function read(role: Role) {
  if(import.meta.env.SSR)return ''
  try { return (role==='guest'?sessionStorage:localStorage).getItem(key(role)) ?? '' } catch { return '' }
}
// 凭据按站点和角色分开保存；游客查单凭据仅保留在当前标签页。
export const useSession = defineStore('session', () => {
  const tokens = ref<Record<Role, string>>({ user: read('user'), player: read('player'), cs: read('cs'),guest:read('guest') })
  const generation = { user:0, player:0 }
  function setToken(role: Role, value: string) {
    if (role === 'user' || role === 'player') generation[role]++
    try {
      const storage=role==='guest'?sessionStorage:localStorage
      if (value) storage.setItem(key(role), value)
      else storage.removeItem(key(role))
    } catch { /* keep the in-memory session if storage is unavailable */ }
    tokens.value[role] = value
  }
  // Reconcile local credentials without ever writing back another tab's change.
  function observeAccount(role:'user'|'player') {
    if(import.meta.env.SSR)return () => {}
    const storageKey=key(role)
    function sync(){
      let value:string
      try{value=localStorage.getItem(storageKey)??''}catch{return}
      if(value===tokens.value[role])return
      generation[role]++
      tokens.value[role]=value
    }
    function changed(e:StorageEvent){if(e.storageArea===localStorage&&(e.key===null||e.key===storageKey))sync()}
    window.addEventListener('storage',changed);sync()
    return ()=>window.removeEventListener('storage',changed)
  }
  // 只让发出请求的那一代会话处理失效，避免旧请求的 401 清掉后来登录的账号。
  function guardRequest(role:'user'|'player',sent: string) {
    if (!sent || tokens.value[role] !== sent) return
    const owner = generation[role]
    return () => {
      if (owner !== generation[role] || tokens.value[role] !== sent) return
      // A different tab may have logged in while this response was in flight.
      const persisted = read(role)
      if (persisted && persisted !== sent) {
        generation[role]++
        tokens.value[role] = persisted
      } else {
        setToken(role, '')
      }
    }
  }
  return { tokens, setToken, guardRequest, observeAccount }
})
export type CustomerRole='user'|'guest'
export function useOrderActor(){
  const session=useSession()
  const role=computed<CustomerRole>(()=>session.tokens.user?'user':'guest')
  const token=computed(()=>session.tokens[role.value])
  return {role,token}
}
