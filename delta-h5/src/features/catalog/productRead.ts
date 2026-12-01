import type {CatalogItem} from './api'
import {positiveId,request} from '../../integrations/http'

type DetailProduct = CatalogItem & { detailMedia?: string | null }
type ProductDetail = DetailProduct & { product?: DetailProduct; categoryName?: string; detailMediaDefault?: string }

// No store or Vue dependency: only read the public detail of the requested product.
export const getProduct = (id:string,signal:AbortSignal) =>
  request<ProductDetail>('/app/product/'+positiveId(id),{signal})
