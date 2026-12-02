export const mediaRatios = { '1:1': '1 / 1', '4:3': '4 / 3', '16:9': '16 / 9', '3:4': '3 / 4', '9:16': '9 / 16' }
export const mediaPositions = { center: 'center', top: 'center top', bottom: 'center bottom', left: 'left center', right: 'right center' }
const presets = ['original', 'contain', 'cover', 'fill'] as const
const fits = ['contain', 'cover', 'fill', 'scale-down'] as const
type Custom = { mode: 'custom'; ratio?: keyof typeof mediaRatios; height?: number; maxHeight?: number
  fit: typeof fits[number]; align: keyof typeof mediaPositions; radius: number }
type DetailMedia = { mode: typeof presets[number] } | Custom

function isChoice<T extends string>(value: unknown, values: readonly T[]): value is T {
  return typeof value === 'string' && values.some(option => option === value)
}
function isInteger(value: unknown, min: number, max: number): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value >= min && value <= max
}

/** Only validated, bounded values reach CSS or an SSR snapshot. */
export function parseDetailMedia(raw: unknown): DetailMedia | undefined {
  if (typeof raw !== 'string' || raw.length > 256) return
  let value: unknown
  try { value = JSON.parse(raw) } catch { return }
  if (!value || typeof value !== 'object' || Array.isArray(value) || !('mode' in value)) return
  const data = value as Record<string, unknown>
  if (isChoice(data.mode, presets) && Object.keys(data).length === 1) return { mode: data.mode }
  if (data.mode !== 'custom' || Object.keys(data).some(key => !['mode', 'ratio', 'height', 'maxHeight', 'fit', 'align', 'radius'].includes(key))) return
  const ratio = isChoice(data.ratio, Object.keys(mediaRatios) as (keyof typeof mediaRatios)[]) ? data.ratio : undefined
  const height = isInteger(data.height, 96, 720) ? data.height : undefined
  if ((ratio === undefined) === (height === undefined) ||
      (data.ratio !== undefined && ratio === undefined) || (data.height !== undefined && height === undefined)) return
  const maxHeight = isInteger(data.maxHeight, height ?? 96, 720) ? data.maxHeight : undefined
  if ((data.maxHeight !== undefined && maxHeight === undefined) || !isChoice(data.fit, fits) ||
      !isChoice(data.align, Object.keys(mediaPositions) as (keyof typeof mediaPositions)[]) || !isInteger(data.radius, 0, 32)) return
  return { mode: 'custom', ratio, height, maxHeight, fit: data.fit, align: data.align, radius: data.radius }
}

export function resolveProductMedia(override: unknown, siteDefault: unknown): DetailMedia {
  return parseDetailMedia(override) ?? parseDetailMedia(siteDefault) ?? { mode: 'cover' }
}

export function detailMediaPresentation(override: unknown, siteDefault: unknown) {
  const config = resolveProductMedia(override, siteDefault)
  if (config.mode !== 'custom') {
    return { mode: config.mode, style: { '--detail-media-fit': config.mode === 'original' ? 'contain' : config.mode } }
  }
  return { mode: config.mode, style: {
    '--detail-media-fit': config.fit,
    '--detail-media-align': mediaPositions[config.align],
    '--detail-media-ratio': config.ratio ? mediaRatios[config.ratio] : 'auto',
    '--detail-media-height': config.height === undefined ? 'auto' : config.height + 'px',
    '--detail-media-max-height': config.maxHeight === undefined ? 'none' : config.maxHeight + 'px',
    '--detail-media-radius': config.radius + 'px'
  } }
}
