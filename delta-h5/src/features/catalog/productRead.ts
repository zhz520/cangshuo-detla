import type {CatalogItem} from './api'
import {positiveId,request} from '../../integrations/http'

// No store or Vue dependency: only read the public detail of the requested product.
export const getProduct = (id:string,signal:AbortSignal) =>
  request<CatalogItem & { product?: CatalogItem; categoryName?: string }>('/app/product/'+positiveId(id),{signal})
