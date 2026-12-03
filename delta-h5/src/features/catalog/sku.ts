import { positiveId,request } from '../../integrations/http'

export type Sku={id:number|string;name:string;price:number|string;currentPrice?:number|string|null;stock:number}
export type SkuCatalog={required:boolean;items:Sku[]}
export async function getSkus(productId:string,signal:AbortSignal) {
  const data=await request<SkuCatalog>('/app/product/'+positiveId(productId)+'/skus',{signal})
  if(!data || typeof data.required!=='boolean' || !Array.isArray(data.items))
    throw new Error('未能读取商品规格，请重试')
  return data
}
