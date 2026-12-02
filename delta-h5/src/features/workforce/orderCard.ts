import { displayPrice } from '../../shared/displayPrice'
import type { ServiceOrder } from './api'

// Read-only presentation of the order snapshot. No lookups, role inference or payment input.
export function orderCard(item: ServiceOrder, hall: boolean) {
  const amount = displayPrice(item.amount)
  const rawRate = String(item.commissionRate ?? '')
  const bp = /^(?:0(?:\.\d{1,4})?|1(?:\.0{1,4})?)$/.test(rawRate) ? Math.round(Number(rawRate)*10000) : null
  const team = (item.requiredPlayerCount ?? 0) > 1
  const designated = item.designatedPlayerId != null
  // Display milestone in yuan, not a backend eligibility/commission rule.
  const large = !!amount && Number(amount) >= 1000
  const tags = [designated && '指定单', team && `${item.requiredPlayerCount} 人协同`, large && '千元高额单'].filter(Boolean)
  if (!tags.length) tags.push(hall ? '普通大厅单' : '普通订单')
  const total = displayPrice(item.settleAmount)
  let income = '', label = ''
  if (hall && amount && bp !== null) {
    // Match settlement's HALF_UP on the commission first (not on the remaining income).
    const cents = BigInt(amount.replace('.', ''))
    const net = cents - (cents*BigInt(bp) + 5000n)/10000n
    income = `${net/100n}.${String(net%100n).padStart(2,'0')}`
    label = team ? '团队预计 · 待分配' : item.requiredPlayerCount === 1 ? '预计到手' : '订单预计合计'
  } else if (!hall && total) {
    // Order.settleAmount is the aggregate even when this player is a teammate.
    income = total; label = '订单结算'
  }
  return { amount, percent: bp === null ? '' : bp/100+'%', income, label, tags,
    tone: designated ? 'designated' : team ? 'team' : large ? 'large' : 'normal' }
}
