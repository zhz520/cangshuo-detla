export const DEFAULT_SITE_TITLE = '电竞服务'

export function siteTitle(value: unknown) {
  return (typeof value === 'string' ? value.trim() : '') || DEFAULT_SITE_TITLE
}

export function cacheSiteTitle(value: unknown) {
  const name = typeof value === 'string' ? value.trim() : ''
  try {
    // Read by the classic entry shell; persist only the public site name, not route titles.
    const key = 'delta-h5:site-title:' + location.host
    if (name) localStorage.setItem(key, name)
    else localStorage.removeItem(key)
  } catch { /* Storage is optional. */ }
}

export function storefrontBrowserTitle(home: boolean, page: string, brand: string) {
  page = page.trim()
  return home || !page || page === brand ? brand : page + ' · ' + brand
}
