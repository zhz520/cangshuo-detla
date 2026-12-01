import request from '@/utils/request'

const base = '/admin/review'
const reviewUrl = id => `${base}/${encodeURIComponent(id)}`

export const adminReviewList = (params, config = {}) => request({ ...config, url: `${base}/list`, method: 'get', params })
export const adminReviewCreate = data => request({ url: base, method: 'post', data })
export const adminReviewUpdate = (id, data) => request({ url: reviewUrl(id), method: 'put', data })
export const adminReviewDelete = id => request({ url: reviewUrl(id), method: 'delete' })
export const adminReviewBatchDelete = ids => request({ url: `${base}/batch-delete`, method: 'post', data: { ids } })

// Use staff catalog routes so disabled products and players can still be found.
const referencePaths = { product: '/cs/product/list', player: '/cs/player/list', user: '/cs/user/list' }
export const searchReviewReference = (kind, keyword) => request({
  url: referencePaths[kind], method: 'get', params: { pageNum: 1, pageSize: 20, keyword: keyword || undefined }, silent: true
})
