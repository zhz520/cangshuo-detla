import { ok } from './admin-routes-browser-fixture.mjs'

export const api = { list: '/system/notice/list', notice: '/system/notice', settings: '/system/config/list', batch: '/system/config/batch' }
export const setting = { id: 71, configKey: 'notice.popup_every_visit', configValue: 'false', configName: '首页公告每次刷新都弹窗', valueType: 'boolean' }

// Only these in-memory rows can change. Capture every method (also outside the
// notice view) so that cancel/retry tests distinguish reads from business writes.
export function noticeFixture() {
  const calls = [], plans = new Map()
  const rows = [
    { id: 41, title: '训练日程', content: '<p>周六开放报名。</p>', status: 1, type: 'system', popupDisplay: 1, sortOrder: 2, createdAt: '2026-01-08T09:00:00' },
    { id: 42, title: '未发布草稿', content: '<p>待核对。</p>', status: 0, type: 'activity', popupDisplay: 0, sortOrder: 4, createdAt: '2026-01-09T10:00:00' }
  ]
  let config = { ...setting }, nextId = 43
  function next(method, path, handler) {
    const key = method + ' ' + path
    if (!plans.has(key)) plans.set(key, [])
    plans.get(key).push(handler)
  }
  async function override({ pathname: path, method, req }) {
    const body = req.postDataJSON(), params = Object.fromEntries(new URL(req.url()).searchParams)
    calls.push({ method, path, ...(body != null && { body }), ...(Object.keys(params).length && { params }) })
    const handler = plans.get(method + ' ' + path)?.shift()
    if (handler) return handler({ body, params })
    if (method === 'GET' && path === api.list) return ok({ records: rows.map(n => ({ ...n })), total: rows.length })
    if (method === 'GET' && path === api.settings) return ok([{ ...config }])
    if (method === 'PUT' && path === api.batch) { config = { ...config, configValue: body[0].configValue }; return ok(null) }
    if (method === 'POST' && path === api.notice) { rows.push({ ...body, id: nextId++ }); return ok(null) }
    if (method === 'PUT' && path === api.notice) { Object.assign(rows.find(n => n.id === body.id), body); return ok(null) }
    if (method === 'POST' && /^\/system\/notice\/\d+\/push$/.test(path)) return ok({ users: 1, players: 0, total: 1 })
  }
  return { next, override, calls, writes: () => calls.filter(c => !['GET', 'HEAD'].includes(c.method)) }
}

export function gate() {
  let release
  const wait = new Promise(resolve => { release = resolve })
  return { wait, release }
}

export async function dialogGeometry(dialog) {
  return dialog.locator('.el-dialog').evaluate(el => {
    const rect = node => {
      const { x, y, width, height, right, bottom } = node.getBoundingClientRect()
      return { x, y, width, height, right, bottom }
    }
    const body = el.querySelector('.el-dialog__body')
    return { viewport: [innerWidth, innerHeight], card: rect(el), header: rect(el.querySelector('header')),
      body: rect(body), footer: rect(el.querySelector('footer')), bodyScroll: body.scrollTop,
      bodyMaxScroll: body.scrollHeight - body.clientHeight, bodyOverflowX: body.scrollWidth - body.clientWidth,
      pageOverflowX: document.documentElement.scrollWidth - innerWidth }
  })
}
