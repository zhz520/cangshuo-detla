import request from '@/utils/request'

const base = '/admin/lucky-wheel'
export const getWheelActivities = params => request({ url: base + '/activities', method: 'get', params, silent: true, loading: false })
export const saveWheelActivity = (id, data) => request({
  url: base + '/activities' + (id == null ? '' : '/' + encodeURIComponent(id)),
  method: id == null ? 'post' : 'put',
  data
})
export const getWheelRecords = params => request({ url: base + '/records', method: 'get', params, silent: true, loading: false })
export const fulfillWheelPrize = id => request({
  url: base + '/records/' + encodeURIComponent(id) + '/fulfill', method: 'post'
})
