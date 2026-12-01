import type { InjectionKey, Ref } from 'vue'
import { request } from '../integrations/http'
import { usePublicResource } from '../shared/useResource'

/** Only non-sensitive presentation flags, shared by the shell and home. */
export const useStorefrontSite=(active:()=>boolean=()=>true)=>usePublicResource(
  ()=>active()?'public:storefront-site:'+window.location.origin:'public:storefront-inactive',
  key=>key.startsWith('public:storefront-site:')?request<Record<string,string>>('/system/config/site'):Promise.resolve(undefined),
)

/** Avatar fallback comes from the current app's tenant, not a separate persistent cache. */
export const storefrontAvatar: InjectionKey<Readonly<Ref<string | undefined>>> = Symbol('storefront-avatar')
