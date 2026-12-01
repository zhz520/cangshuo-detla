import request from '@/utils/request'

const base = '/admin/review'
const reviewUrl = id => `${base}/${encodeURIComponent(id)}`

export const adminReviewList = (params, config = {}) => request({ ...config, url: `${base}/list`, method: 'get', params })
export const adminReviewCreate = data => request({ url: base, method: 'post', data })
export const adminReviewUpdate = (id, data) => request({ url: reviewUrl(id), method: 'put', data })
export const adminReviewDelete = id => request({ url: reviewUrl(id), method: 'delete' })
export const adminReviewBatchDelete = ids => request({ url: `${base}/batch-delete`, method: 'post', data: { ids } })

export const searchReviewReference = (kind, keyword) => request({
  url: `${base}/references`, method: 'get', params: { kind, keyword: keyword || undefined }, silent: true
})
