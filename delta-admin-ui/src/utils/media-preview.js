import { thumbnailUrl } from './image.js'

export function canonicalMediaPath(path) {
  return /^\/file\/(?:[a-z\d][a-z\d-]{0,47}\/)?\d{4}\/\d{2}\/\d{2}\/[a-f\d-]{32,36}\.(?:jpe?g|png|gif)$/i.test(path) ? path : ''
}

// Use a query only for display; mutations and clipboard always use the original URL.
export function mediaPreviewUrl(path, versionedUrl, width, fallbackVersion) {
  const canonicalUrl = canonicalMediaPath(path)
  if (!canonicalUrl) return ''
  const url = width ? thumbnailUrl(canonicalUrl, width) : canonicalUrl
  const prefix = canonicalUrl + '?v='
  if (versionedUrl?.startsWith(prefix)) return url + versionedUrl.slice(canonicalUrl.length)
  return fallbackVersion == null ? url : url + '?v=' + encodeURIComponent(fallbackVersion)
}
