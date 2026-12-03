import request from '@/utils/request'

const base = '/admin/media'
const silent = { silent: true }

export function listMedia(params) {
  return request.get(base, { params, ...silent })
}

function sendFile(path, file, pinned) {
  const data = new FormData()
  data.append('file', file)
  if (typeof pinned === 'boolean') data.append('pinned', String(pinned))
  return request.post(base + path, data, silent)
}

export const uploadMedia = (file, pinned) => sendFile('/upload', file, pinned)
export const replaceMedia = (id, file) => sendFile('/' + id + '/replace', file)
export const pinMedia = (id, pinned) => request.patch(base + '/' + id + '/pin', { pinned }, silent)
export const renameMedia = (id, name) => request.patch(base + '/' + id + '/name', { name }, silent)
export const compressMedia = id => request.post(base + '/' + id + '/compress', null, silent)
export const getMediaReferences = (id, signal) => request.get(base + '/' + id + '/references', { ...silent, signal })
