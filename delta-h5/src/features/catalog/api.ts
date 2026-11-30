import type { Category, PageProduct, Product, PublicPlayerVO, PagePublicPlayerVO } from '../../../../contracts/api-types'
import { positiveId, request } from '../../integrations/http'

// Public rich-detail adds presentation keys to the existing Product shape.
export type CatalogItem = Product & { serviceContent?: string; detail?: string; minPrice?: number; purchaseMode?: string;skuRequired?:boolean;skuStartingPrice?:number|string }
export const getFeatured = (categoryId?:string,orderBy?:string,signal?:AbortSignal) => request<CatalogItem[] | PageProduct>('/product/recommend',{query:{categoryId,orderBy},signal})
export const getCategories = () => request<Category[]>('/product/category/tree')
export const getProducts = (filter:{ categoryId?:string;parentCategoryId?:string;keyword?:string;orderBy?:string;orderDir?:string },pageNum:number,signal:AbortSignal) =>
  request<CatalogItem[] | {records?:CatalogItem[];pages?:number|string}>('/product/list',{query:{...filter,pageNum,pageSize:24},signal})
export const getFlashSale=(id:string,signal?:AbortSignal,token='')=>request<{active?:boolean;price?:number|string;remainingStock?:number;endAt?:string;claimed?:boolean}>('/product/flash-sale/active',{query:{productId:positiveId(id)},signal,token,role:'user'})
export type PlayerFilter = { level?: string; keyword?: string }
export const getPlayers = (pageNum: number, signal?: AbortSignal, filter:PlayerFilter={}) =>
  request<PagePublicPlayerVO>('/app/players', { query: { pageNum, pageSize: 12, level:filter.level||undefined, keyword:filter.keyword||undefined }, signal })
export const getPlayerCategories=()=>request<Array<{id:number;name:string}>>('/app/players/categories')
export const getPlayer = (id: string, signal?:AbortSignal) =>
  request<PublicPlayerVO>('/app/players/' + positiveId(id),{signal})

export function records<T>(value: T[] | { records?: T[] } | undefined): T[] {
  return Array.isArray(value) ? value : Array.isArray(value?.records) ? value.records : []
}
