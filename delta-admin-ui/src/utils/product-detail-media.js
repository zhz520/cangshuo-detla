export const detailMediaModes = [
  ['original', '原图自适应'],
  ['contain', '完整显示'],
  ['cover', '满幅裁切'],
  ['fill', '拉伸填充'],
  ['custom', '自定义']
]
export const detailMediaRatios = { '1:1': '1 / 1', '4:3': '4 / 3', '16:9': '16 / 9', '3:4': '3 / 4', '9:16': '9 / 16' }
export const detailMediaAlignments = { center: '居中', top: '顶部', bottom: '底部', left: '左侧', right: '右侧' }
export const detailMediaFits = [...detailMediaModes.slice(1, 4), ['scale-down', '只缩小，不放大']]
export const detailMediaCustom = { mode: 'custom', ratio: '16:9', fit: 'cover', align: 'center', radius: 16 }
const fields = new Set(['mode', 'ratio', 'height', 'maxHeight', 'fit', 'align', 'radius'])

export function parseDetailMedia(value) {
  if (typeof value !== 'string' || value.length > 256) return null
  try {
    const data = JSON.parse(value)
    if (!data || typeof data !== 'object' || Array.isArray(data) ||
        !detailMediaModes.some(([mode]) => data.mode === mode)) return null
    if (data.mode !== 'custom') return Object.keys(data).length === 1 ? { mode: data.mode } : null
    if (Object.keys(data).some(key => !fields.has(key))) return null
    const bounded = (n, min, max) => Number.isInteger(n) && n >= min && n <= max
    const choice = (values, key) => typeof key === 'string' && Object.hasOwn(values, key)
    const ratio = choice(detailMediaRatios, data.ratio)
    const height = bounded(data.height, 96, 720)
    if (ratio === height || (data.ratio !== undefined && !ratio) || (data.height !== undefined && !height) ||
        !detailMediaFits.some(([fit]) => data.fit === fit) ||
        !choice(detailMediaAlignments, data.align) || !bounded(data.radius, 0, 32) ||
        (data.maxHeight !== undefined && !bounded(data.maxHeight, height ? data.height : 96, 720))) return null
    return {
      mode: 'custom', ...(ratio ? { ratio: data.ratio } : { height: data.height }),
      ...(data.maxHeight === undefined ? {} : { maxHeight: data.maxHeight }),
      fit: data.fit, align: data.align, radius: data.radius
    }
  } catch {
    return null
  }
}

export function detailMediaLabel(value) {
  return detailMediaModes.find(([mode]) => mode === parseDetailMedia(value)?.mode)?.[1] ?? '全站默认'
}
