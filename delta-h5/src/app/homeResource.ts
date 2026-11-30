import { inject, type InjectionKey } from 'vue'
import { useScopedResource } from '../shared/useScopedResource'
import { takePublicHome,takeReadyPublicHome } from './homeWindow'
export const createHomeResource=(active:()=>boolean,initial?:typeof takeReadyPublicHome)=>useScopedResource(()=>active()?'home':'',takePublicHome,()=>initial?.()??takeReadyPublicHome())
export const homeKey: InjectionKey<ReturnType<typeof createHomeResource>>=Symbol('visible-home')
export function useHomeResource(){
  const resource=inject(homeKey)
  if(!resource)throw new Error('首页缺少页面上下文')
  return resource
}
