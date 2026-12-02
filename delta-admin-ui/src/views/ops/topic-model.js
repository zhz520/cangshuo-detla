const DAY = 86_400_000
const shanghaiDay = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit' })
export function defaultRange(now = new Date(), days = 7) {
  const endDate = shanghaiDay.format(now)
  return { startDate: new Date(Date.parse(endDate) - (days - 1) * DAY).toISOString().slice(0, 10), endDate }
}

export function rangeError({ startDate, endDate }, maxDays = 90) {
  const valid = d => /^\d{4}-\d{2}-\d{2}$/.test(d) && Number.isFinite(Date.parse(d)) && new Date(d).toISOString().slice(0, 10) === d
  if (!valid(startDate) || !valid(endDate)) return '请输入完整的开始和结束日期'
  if (startDate > endDate) return '开始日期不能晚于结束日期'
  if (Date.parse(endDate) - Date.parse(startDate) >= maxDays * DAY) return `查询范围不能超过 ${maxDays} 天（含首尾）`
  return ''
}

const count = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 2 })
const yuan = new Intl.NumberFormat('zh-CN', { style: 'currency', currency: 'CNY' })
export function formatMetric(value, kind = 'text') {
  if (value == null || value === '') return '—'
  if (kind === 'text') return String(value)
  if (kind === 'time') return String(value).replace('T', ' ')
  if (!Number.isFinite(Number(value))) return '—'
  if (kind === 'money') return yuan.format(value)
  return count.format(value) + (kind === 'percent' ? '%' : '')
}

export function pageData(rows, total) {
  if (!Array.isArray(rows) || !Number.isSafeInteger(total) || total < 0) throw new Error('明细分页数据不完整，请重新查询')
  return { rows, total }
}

export function readError(error) {
  const code = Number(error?.response?.status ?? error?.code)
  if (code === 403) return '当前账号没有此操作的权限'
  return error?.response?.data?.msg || error?.message || '暂时无法读取数据，请重试'
}
