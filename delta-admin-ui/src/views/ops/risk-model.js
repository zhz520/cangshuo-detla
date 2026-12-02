import { pageData } from './topic-model.js'

export const overviewBasis = '当前租户累计事件；有效白名单按查询时刻统计。下方筛选仅影响明细。'
export const riskMetrics = [
  { key: 'totalEvents', label: '累计事件', kind: 'count' },
  { key: 'openEvents', label: '待复核', kind: 'count' },
  { key: 'whitelistedEvents', label: '白名单命中', kind: 'count' },
  { key: 'activeWhitelist', label: '有效白名单', kind: 'count' }
]
export const reviewChoices = [{ value: 'CONFIRMED', label: '确认风险' }, { value: 'DISMISSED', label: '排除风险' }]
export const statusChoices = [{ value: 'OPEN', label: '待复核' }, ...reviewChoices]
const events = { CAPTCHA_REJECTED: '验证码未通过', VERIFY_RATE_LIMITED: '验证频率超限', CHALLENGE_REJECTED: '挑战请求未通过', CHALLENGE_RATE_LIMITED: '挑战请求频率超限' }
export const reasonChoices = Object.entries(events).map(([value,label]) => ({ value,label }))
export const reasonMetrics = [{ key: 'count', label: '事件数', kind: 'count' }]
export function riskOverview(data) {
  if (!Array.isArray(data?.byReason)) throw new Error('风控原因统计不完整，请重新加载')
  return { ...data, byReason: data.byReason.map(item => ({ ...item, label: events[item.reason] || item.reason })) }
}
export const eventColumns = [
  { key: 'occurredAt', label: '发生时间', kind: 'time' }, { key: 'mode', label: '模式', format: v => v === 'OBSERVE' ? '仅观察' : (v || '—') }, { key: 'eventType', label: '事件类型', format: v => events[v] || v },
  { key: 'playerId', label: '打手 ID' }, { key: 'orderId', label: '订单 ID' },
  { key: 'whitelistHit', label: '白名单', format: v => v === true ? '已命中' : v === false ? '未命中' : '—' },
  { key: 'status', label: '复核状态', format: v => statusChoices.find(c => c.value === v)?.label || v },
  { key: 'note', label: '复核说明' }, { key: 'reviewedBy', label: '复核人 ID' }, { key: 'reviewedAt', label: '复核时间', kind: 'time' }
]
export const whitelistColumns = [
  { key: 'playerId', label: '打手 ID' }, { key: 'expiresAt', label: '到期时间（北京）', kind: 'time' },
  { key: 'reason', label: '原因' }, { key: 'active', label: '状态', format: (v,row) => row.revokedAt ? '已移除' : v === true ? '生效中' : v === false ? '已到期' : '—' },
  { key: 'createdBy', label: '创建人 ID' }, { key: 'revokedBy', label: '移除人 ID' }, { key: 'revokedAt', label: '移除时间', kind: 'time' }
]
export const canReview = row => row.status === 'OPEN'
export const canMaintain = row => row.active === true
export const riskPage = data => pageData(data?.records, data?.total)
export function riskPayload(mode, form, now = Date.now()) {
  if (mode === 'remove') return undefined
  const note = form.note?.trim()
  if (!note || note.length > 240) throw new Error('请填写 1 至 240 字的说明')
  if (mode === 'review') {
    if (!reviewChoices.some(s => s.value === form.status)) throw new Error('请选择复核结论')
    return { status: form.status, note }
  }
  if (!['add', 'edit'].includes(mode)) throw new Error('未知维护操作')
  if (!/^\d{4}-\d{2}-\d{2}T\d\d:\d\d$/.test(form.expiresAt)) throw new Error('请选择有效的到期时间')
  const expiresAt = form.expiresAt + ':00'
  const due = Date.parse(expiresAt + '+08:00')
  if (!Number.isFinite(due) || due <= now) throw new Error('到期时间必须晚于当前北京时间')
  if (due - now > 30 * 86400000) throw new Error('白名单有效期最多 30 天')
  const payload = { expiresAt, reason: note }
  if (mode === 'add') {
    if (!/^[1-9]\d{0,18}$/.test(form.playerId) || (form.playerId.length === 19 && form.playerId > '9223372036854775807')) throw new Error('请输入有效的打手 ID')
    payload.playerId = form.playerId
  }
  return payload
}
