import request from '@/utils/request'

const base = '/admin/media'
const silent = { silent: true }

export function listMedia(params) {
  return request.get(base, { params, ...silent })
}

function sendFile(path, file, pinned, onUploadProgress) {
  const data = new FormData()
  data.append('file', file)
  if (typeof pinned === 'boolean') data.append('pinned', String(pinned))
  return request.post(base + path, data, { ...silent, onUploadProgress })
}

export const uploadMedia = (file, pinned, onUploadProgress) => sendFile('/upload', file, pinned, onUploadProgress)
// 文件替换与新建上传分开：替换用媒体记录编号，上传才指定是否保留。
export const replaceMedia = (id, file) => sendFile('/' + id + '/replace', file)
export const pinMedia = (id, pinned) => request.patch(base + '/' + id + '/pin', { pinned }, silent)
export const renameMedia = (id, name) => request.patch(base + '/' + id + '/name', { name }, silent)
export const compressMedia = id => request.post(base + '/' + id + '/compress', {}, silent)
export const getMediaReferences = (id, signal) => request.get(base + '/' + id + '/references', { ...silent, signal })
export const deleteMedia = (id, force = false) => request.delete(base + '/' + id, {
  ...silent, timeout: 35000, params: force ? { force: true } : undefined
})
// A batch shares one reference scan with a transaction per item.
const longTask = { ...silent, timeout: 180000 }
export const deleteMediaBatch = (ids, force = false) => request.post(base + '/delete-batch', { ids, force }, longTask)
export const maintainMedia = (action, ids) => request.post(base + '/maintenance/' + action, ids ? { ids } : {}, silent)
export const getMediaMaintenance = signal => request.get(base + '/maintenance/status', { ...silent, signal })
export const stopMediaMaintenance = id => request.post(base + '/maintenance/' + encodeURIComponent(id) + '/stop', {}, silent)
