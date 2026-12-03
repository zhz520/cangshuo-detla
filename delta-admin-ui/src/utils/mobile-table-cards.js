const wideLabels = /操作|商品|内容|原因|备注|说明|地址|订单号|手机号|昵称|标题|链接|凭证|资料|详情/

function headerLabels(table) {
  const rows = [...table.querySelectorAll('.el-table__header-wrapper thead tr')]
  const headerRow = rows[rows.length - 1]
  return [...(headerRow?.querySelectorAll('th') || [])]
    .map(cell => cell.querySelector('.cell')?.textContent?.trim() || '')
}

function decorateTable(table) {
  const labels = headerLabels(table)
  if (!labels.length) return
  table.classList.add('mobile-card-table')
  for (const row of table.querySelectorAll('.el-table__body-wrapper tbody tr')) {
    const cells = [...row.children].filter(cell => cell.matches('td'))
    cells.forEach((cell, index) => {
      const label = labels[index] || (index === 0 ? '选择' : '信息')
      cell.dataset.mobileLabel = label
      cell.classList.toggle('mobile-cell-wide', wideLabels.test(label) || Boolean(cell.querySelector('.el-input, .el-textarea, .el-select')))
    })
  }
}

// Keep the compact PC adapter unchanged. Only staff business routes opt in to V4,
// including their teleported dialogs and nested/expanded detail tables.
const businessPath = /^\/h5\/(?:order|product|user|player|player-level|rewards|invitations|material-review|staff-shifts|privacy-requests|settlements|marketing|statistics|ops-analytics|grab-risk|complaint|refund|replace|relay|fulfillment-review|withdraw|deposit-refunds|platform|wechat|system)(?:\/|$)/

function decorateBusinessTable(table) {
  if (table.classList.contains('biz-core-table')) return
  const heads = [...table.querySelectorAll('.el-table__header-wrapper thead th')]
    .filter(th => th.closest('.el-table') === table)
  if (!heads.length) return
  // Match Element column IDs, not positions: nested tables, expansion rows
  // and conditional action columns must never inherit the outer labels.
  const labels = new Map()
  const columnId = cell => [...cell.classList].find(name => name.includes('_column_'))
  for (const th of heads) {
    const key = columnId(th)
    if (key) labels.set(key, th.querySelector('.cell')?.textContent.trim() || (th.querySelector('.el-checkbox') ? '选择' : '展开'))
  }
  // Sorting, selection of the whole page and header filters stay reachable.
  table.classList.add('mobile-card-table', 'biz-fallback-table')
  table.classList.toggle('biz-has-head-actions', heads.some(th => th.querySelector('.el-checkbox, .caret-wrapper, .el-table__column-filter-trigger')))
  for (const cell of table.querySelectorAll('.el-table__body > tbody > tr > td')) {
    if (cell.closest('.el-table') !== table) continue
    const label = labels.get(columnId(cell))
    if (!label) continue
    cell.dataset.mobileLabel = label
    cell.classList.toggle('mobile-cell-wide', wideLabels.test(label) || !!cell.querySelector('.el-input, .el-textarea, .el-select'))
  }
}

// Shared desktop views keep their own headings. On staff H5, the shell already
// names the route. Hide only a matching, non-interactive lead heading (never
// section headings, dialog titles, actions or a header containing instructions).
function reconcileRouteTitle(root, shell) {
  const page = root.querySelector('.h5-page-frame:not([inert])')
  if (!page) return
  const title = shell.querySelector('.h5-header h1')?.textContent?.trim()
  const header = page.querySelector('.el-card__header, .page-header, .report-heading')
  const label = header?.querySelector('.page-header-title, h1, h2, h3, strong, span')
  const first = page.querySelector('h1,h2')
  const candidate = [label, first].find(el => title && el?.textContent.trim() === title &&
    !el.children.length && !el.closest('[role="dialog"],button,a,label,summary,.el-tabs__content,.el-table'))
  const target = candidate && header?.contains(candidate) && header.textContent.trim() === title &&
    !header.querySelector('button,a,input,select,textarea,[tabindex],[role="button"],img,svg') ? header : candidate
  for (const previous of page.querySelectorAll('[data-staff-repeat-title]')) {
    if (previous !== target) previous.removeAttribute('data-staff-repeat-title')
  }
  if (target && !target.hasAttribute('data-staff-repeat-title')) target.setAttribute('data-staff-repeat-title', '')
}

export function installMobileTableCards(root, compactQuery = window.matchMedia('(max-width: 768px)')) {
  if (!root) return () => {}
  let frame = 0
  const apply = () => {
    frame = 0
    const shell = root.closest('.h5-shell')
    if (shell && document.documentElement.dataset.adminShell === 'h5') reconcileRouteTitle(root, shell)
    if (shell && document.documentElement.dataset.adminShell === 'h5' && businessPath.test(location.pathname)) {
      for (const table of root.querySelectorAll('.el-table')) decorateBusinessTable(table)
      for (const table of document.body.querySelectorAll('.el-overlay .el-table')) {
        if (!root.contains(table)) decorateBusinessTable(table)
      }
      return
    }
    if (!compactQuery.matches) {
      for (const table of root.querySelectorAll('.mobile-card-table')) table.classList.remove('mobile-card-table')
      return
    }
    for (const table of root.querySelectorAll('.el-table')) decorateTable(table)
  }
  const schedule = () => { if (!frame) frame = requestAnimationFrame(apply) }
  const observer = new MutationObserver(schedule)
  observer.observe(root, { childList: true, subtree: true })
  const overlays = root.closest('.h5-shell') ? new MutationObserver(records => {
    if (records.some(({ target, addedNodes }) => !root.contains(target) &&
      (target.closest?.('.el-overlay') || [...addedNodes].some(node => node.matches?.('.el-overlay'))))) schedule()
  }) : null
  overlays?.observe(document.body, { childList: true, subtree: true })
  const onMediaChange = () => schedule()
  if (compactQuery.addEventListener) compactQuery.addEventListener('change', onMediaChange)
  else compactQuery.addListener(onMediaChange)
  schedule()
  return () => {
    observer.disconnect()
    overlays?.disconnect()
    cancelAnimationFrame(frame)
    if (compactQuery.removeEventListener) compactQuery.removeEventListener('change', onMediaChange)
    else compactQuery.removeListener(onMediaChange)
  }
}
