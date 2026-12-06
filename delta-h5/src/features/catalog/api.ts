// 商品目录和秒杀预览可在未登录状态读取；个性化报价继续使用调用方的会话。
import type { Category, PageProduct, Product, PublicPlayerVO, PagePublicPlayerVO } from '../../../../contracts/api-types'
import { positiveId, request } from '../../integrations/http'
import type { FlashState, SaleWindow } from './flashWindow'

// Public rich-detail adds presentation keys to the existing Product shape.
import type { PurchaseRules } from './purchaseRules'
export type CatalogItem = Product & PurchaseRules & { cardMedia?: string | null; serviceContent?: string; detail?: string; minPrice?: number; purchaseMode?: string;skuRequired?:boolean;skuStartingPrice?:number|string }
export const getFeatured = (categoryId?:string,orderBy?:string,signal?:AbortSignal) => request<CatalogItem[] | PageProduct>('/product/recommend',{query:{categoryId,orderBy},signal})
export const getCategories = () => request<Category[]>('/product/category/tree')
export const getProducts = (filter:{ categoryId?:string;parentCategoryId?:string;keyword?:string;orderBy?:string;orderDir?:string },pageNum:number,signal:AbortSignal) =>
  request<CatalogItem[] | {records?:CatalogItem[];pages?:number|string}>('/product/list',{query:{...filter,pageNum,pageSize:24},signal})
export type ProductFlashSale = Partial<SaleWindow> & {
  id?: number|string; active: boolean; purchaseRestricted?: boolean; state?: FlashState; price?: number|string; claimed?: boolean
  startsAt?: string; endsAt?: string; serverNow?: number; nextTransitionAt?: number
}
export type HomeFlashSale = SaleWindow & {
  id: number|string; productId: number|string; name: string; productName: string; price: number|string; published: boolean
  productImage?: string|null; originalPrice?: number|string|null; soldCount: number; totalStock: number; state: FlashState
}
export const getFlashSale=(id:string,signal?:AbortSignal,token='')=>request<ProductFlashSale>('/product/flash-sale/active',{query:{productId:positiveId(id)},signal,token,role:'user'})
export const getHomeFlashSales=(signal?:AbortSignal)=>request<{serverNow:number;items:HomeFlashSale[]}>('/product/flash-sale/home',{signal})
export type PlayerFilter = { level?: string; keyword?: string }
export type PublicPlayerCard = PublicPlayerVO & { levelIconPreset?: string; levelIconUrl?: string }
export const getPlayers = (pageNum: number, signal?: AbortSignal, filter:PlayerFilter={}) =>
  request<PagePublicPlayerVO & { records?: PublicPlayerCard[] }>('/app/players', { query: { pageNum, pageSize: 12, level:filter.level||undefined, keyword:filter.keyword||undefined }, signal })
export const getPlayerCategories=()=>request<Array<{id:number;name:string;iconPreset?:string;iconUrl?:string}>>('/app/players/categories')
export const getPlayer = (id: string, signal?:AbortSignal) =>
  request<PublicPlayerCard>('/app/players/' + positiveId(id),{signal})

export function records<T>(value: T[] | { records?: T[] } | undefined): T[] {
  return Array.isArray(value) ? value : Array.isArray(value?.records) ? value.records : []
}
