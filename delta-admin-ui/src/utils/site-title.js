export const DEFAULT_ADMIN_TITLE = '管理后台'

const text = value => typeof value === 'string' ? value.trim() : ''

export function cacheAdminTitle(config) {
  const title = text(config.site_admin_title) || text(config.site_name)
  try {
    // Read by the classic entry title script; this cache never seeds the site store's business data.
    const key = 'delta-admin-ui:site-title:' + location.host
    if (title) localStorage.setItem(key, title)
    else localStorage.removeItem(key)
  } catch { /* Storage is optional. */ }
  return title || DEFAULT_ADMIN_TITLE
}

export function adminBrowserTitle(page, brand) {
  page = text(page)
  return !page || page === brand ? brand : page + ' - ' + brand
}
