// 同源独立脚本：入口分包缺失时它也能打开恢复面板，不依赖 Vue 或任何动态资源。
(() => {
  const root = document.documentElement
  const mobile = /^\/(?:h5|mobile)(?:\/|$)/.test(location.pathname)
  const shell = () => document.getElementById('admin-boot')
  const mount = () => document.getElementById('app-root')
  root.dataset.bootShell = mobile ? 'h5' : 'pc'
  try {
    const saved = localStorage.getItem(mobile ? 'delta:staff-h5:theme' : 'delta:admin:theme')
    if (['light', 'dark', 'frost'].includes(saved)) root.dataset.bootTheme = saved
  } catch { /* Storage is optional. */ }

  window.addEventListener('error', event => {
    const script = event.target
    if (script?.tagName !== 'SCRIPT' || script.type !== 'module' || !shell() || !script.src) return
    const url = new URL(script.src, location.href)
    if (url.origin !== location.origin || !url.pathname.startsWith('/assets/')) return
    const key = 'delta:admin:recovered:' + location.pathname
    try {
      if (Date.now() - Number(sessionStorage.getItem(key)) >= 300000) {
        sessionStorage.setItem(key, String(Date.now()))
        location.reload()
        return
      }
    } catch { /* With no persisted guard, never reload automatically. */ }
    shell()?.setAttribute('data-failed', '')
    if (mount()) mount().inert = true
  }, true)

  const links = () => {
    const home = document.getElementById('admin-boot-home')
    if (home && mobile) home.href = '/h5/dashboard'
    document.getElementById('admin-boot-reload')?.addEventListener('click', e => {
      e.preventDefault()
      location.reload()
    })
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', links, { once: true })
  else links()
})()
