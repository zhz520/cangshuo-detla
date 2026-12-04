// 只重试资源失败，不重放业务请求；无 sessionStorage 时直接给出手动恢复。
const key = 'delta:admin:recovered'
const pathOnly = path => String(path || location.pathname).split(/[?#]/, 1)[0]
let useReload = false

export function isChunkFailure(error) {
  return /ChunkLoadError|Loading (?:CSS )?chunk [^\n]+ failed|Failed to fetch dynamically imported module|error loading dynamically imported module|Importing a module script failed|Unable to preload CSS/i
    .test(String(error?.name || '') + ' ' + String(error?.message || error || ''))
}

export function recoverChunk(target = location.pathname) {
  if (useReload) return true
  if (typeof target !== 'string' || !target.startsWith('/') || target.startsWith('//') || target.includes('\\')) return false
  try {
    if (sessionStorage.getItem(key) === pathOnly(target)) return false
    sessionStorage.setItem(key, pathOnly(target))
  } catch { return false }
  useReload = true
  const href = new URL(target, location.href).href
  if (href === location.href) location.reload()
  else location.replace(href)
  return true
}

export function clearRecovery(path) {
  try {
    if (!useReload && sessionStorage.getItem(key) === pathOnly(path)) sessionStorage.removeItem(key)
  } catch { /* Storage is optional. */ }
}

export function revealApp() {
  const root = document.getElementById('app-root')
  if (root) root.inert = false
  document.getElementById('admin-boot')?.remove()
  delete document.documentElement.dataset.bootTheme
  delete document.documentElement.dataset.bootShell
}

export function showBootFailure() {
  document.getElementById('admin-boot')?.setAttribute('data-failed', '')
}
