import { request } from '../integrations/http'
import { usePublicResource } from '../shared/useResource'

/** Only non-sensitive presentation flags, shared by the shell and home. */
export const useStorefrontSite=(active:()=>boolean=()=>true)=>usePublicResource(
  ()=>active()?'public:storefront-site':'public:storefront-inactive',
  key=>key==='public:storefront-site'?request<Record<string,string>>('/system/config/site'):Promise.resolve(undefined),
)
