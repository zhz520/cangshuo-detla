/* Classic, same-origin entry: also runs with the Vue entry or a route chunk still in flight.
 * The warm hint is paint only. It never supplies switch options, identity or API data. */
(() => {
  // SSR already has this request's title. Only the static shell needs a warm hint.
  if (!document.documentElement.hasAttribute('data-home-ssr')) {
    try {
      const title = (localStorage.getItem('delta-h5:site-title:' + location.host) || '').trim()
      if (title) document.title = title
      const font = localStorage.getItem('delta-h5:site-font:' + location.host)
      if (['lxgw-wenkai','smiley-sans','source-han-sans','source-han-sans-heavy','source-han-serif','resource-han-rounded'].includes(font)) {
        // A saved choice may be stale; wait for this visit’s tenant settings before fetching.
        document.documentElement.dataset.siteFontPending = ''
        document.documentElement.dataset.siteFont = font
      }
    } catch { /* Storage is optional. */ }
  }
  // Fetch compiled view code, not tenant data. Never warm the storefront for callbacks
  // or deep links; the age gate remains the only path to mounting the actual home view.
  const home=document.currentScript?.dataset.homeModule
  if(location.pathname==='/' && !location.search && !location.hash && /^\/assets\/[\w.-]+\.js$/.test(home||'')){
    for(const url of [home,...(document.currentScript.dataset.homeDeps||'').split(' ')]){
      if(!/^\/assets\/[\w.-]+\.(js|css)$/.test(url))continue
      const link=document.createElement('link')
      if(url.endsWith('.css')){link.rel='preload';link.as='style'}
      else link.rel='modulepreload'
      link.crossOrigin='anonymous';link.href=url;document.head.append(link)
    }
  }
  try {
    const hint = JSON.parse(localStorage.getItem('delta-h5:paint:' + location.host) || 'null')
    if (hint && ['default','dark','neumorphism'].includes(hint.id) &&
        Number.isFinite(hint.until) && hint.until > Date.now() && hint.until <= Date.now()+86400000) {
      document.documentElement.dataset.theme = hint.id
      const meta = document.querySelector('meta[name="theme-color"]')
      if (meta) meta.setAttribute('content', hint.id === 'dark' ? '#111113' : hint.id === 'neumorphism' ? '#e8edf5' : '#F5F5F6')
    } else if (matchMedia('(prefers-color-scheme: dark)').matches) {
      const meta = document.querySelector('meta[name="theme-color"]')
      if (meta) meta.setAttribute('content', '#111113')
    }
  } catch { /* Blocked storage or bad hint: CSS follows the OS until the tenant replies. */ }

})()
