import { mediaPositions, mediaRatios, resolveProductMedia } from './detailMedia'

/** A stable frame leaves original images at their aspect ratio without layout shift on decode. */
export function cardMediaPresentation(override: unknown, siteDefault: unknown) {
  const media = resolveProductMedia(override, siteDefault)
  if (media.mode !== 'custom') return { mode: media.mode, style: {
    '--card-media-fit': media.mode === 'original' ? 'scale-down' : media.mode,
  } }
  return { mode: media.mode, style: {
    '--card-media-fit': media.fit,
    '--card-media-position': mediaPositions[media.align],
    '--card-media-ratio': media.ratio ? mediaRatios[media.ratio] : 'auto',
    '--card-media-height': media.height === undefined ? 'auto' : media.height + 'px',
    '--card-media-max-height': media.maxHeight === undefined ? 'none' : media.maxHeight + 'px',
    '--card-media-radius': media.radius + 'px',
  } }
}
