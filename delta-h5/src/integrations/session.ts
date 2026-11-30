import { defineStore } from 'pinia'
import { computed,ref } from 'vue'
import type { Role } from './http'

const key = (role: Role) => `delta-h5:session:${location.host}:${role}`
function read(role: Role) {
  if(import.meta.env.SSR)return ''
  try { return (role==='guest'?sessionStorage:localStorage).getItem(key(role)) ?? '' } catch { return '' }
}
export const useSession = defineStore('session', () => {
  const tokens = ref<Record<Role, string>>({ user: read('user'), player: read('player'), cs: read('cs'),guest:read('guest') })
  let userGeneration = 0
  function setToken(role: Role, value: string) {
    if (role === 'user') userGeneration++
    try {
      const storage=role==='guest'?sessionStorage:localStorage
      if (value) storage.setItem(key(role), value)
      else storage.removeItem(key(role))
    } catch { /* keep the in-memory session if storage is unavailable */ }
    tokens.value[role] = value
  }
  function guardUserRequest(sent: string) {
    if (!sent || tokens.value.user !== sent) return
    const generation = userGeneration
    return () => {
      if (generation !== userGeneration || tokens.value.user !== sent) return
      // A different tab may have logged in while this response was in flight.
      const persisted = read('user')
      if (persisted && persisted !== sent) {
        userGeneration++
        tokens.value.user = persisted
      } else {
        setToken('user', '')
      }
    }
  }
  return { tokens, setToken, guardUserRequest }
})
export type CustomerRole='user'|'guest'
export function useOrderActor(){
  const session=useSession()
  const role=computed<CustomerRole>(()=>session.tokens.user?'user':'guest')
  const token=computed(()=>session.tokens[role.value])
  return {role,token}
}
