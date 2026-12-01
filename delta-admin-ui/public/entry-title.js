(() => {
  try {
    const title = (localStorage.getItem('delta-admin-ui:site-title:' + location.host) || '').trim()
    if (title) document.title = title
  } catch { /* Storage is optional. */ }
})()
