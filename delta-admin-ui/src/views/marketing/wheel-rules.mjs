import { validInt } from '../product/product-rules.mjs'

export const PRIZE_TYPES = Object.freeze({ COUPON: '优惠券', PHYSICAL: '实物或服务', NONE: '谢谢参与' })
export const MAX_PRIZES = 12
export const MAX_PERSON_CHANCES = 1000
export const MAX_PRIZE_WEIGHT = 1000000
export const MAX_PRIZE_STOCK = 1000000
export const wheelIconPath = /^\/file\/(?:[A-Za-z0-9_-]+\/)*[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]+)+$/
export const newPrize = () => ({ id: null, name: '', icon: '', type: 'PHYSICAL', couponId: '', weight: 1, totalStock: 1, remainingStock: null })
export const newActivity = () => ({
  id: null, name: '', enabled: false, maxChancesPerUser: 1, rules: '', prizes: [
    { ...newPrize(), name: '谢谢参与', type: 'NONE', totalStock: 0 },
    newPrize()
  ]
})
export function editActivity(activity) {
  return {
    id: activity.id, name: activity.name ?? '', enabled: Boolean(activity.enabled),
    maxChancesPerUser: activity.maxChancesPerUser, rules: activity.rules ?? '',
    prizes: [...(activity.prizes || [])].sort((a, b) => a.sortOrder - b.sortOrder).map(prize => ({
      ...newPrize(), ...prize, couponId: prize.couponId == null ? '' : String(prize.couponId)
    }))
  }
}

export function wheelProbability(prizes) {
  const weights = prizes.map(prize => validInt(prize.weight) ? prize.weight : 0)
  const total = weights.reduce((a, b) => a + b, 0)
  if (!total) return weights
  // Allocate the last hundredths by remainder so the displayed percentages sum to 100.00%.
  const values = weights.map(weight => Math.floor(weight * 10000 / total))
  let unallocated = 10000 - values.reduce((a, b) => a + b, 0)
  const remainders = weights.map((weight, index) => [index, weight * 10000 % total])
    .sort((a, b) => b[1] - a[1] || a[0] - b[0])
  for (const [index] of remainders) {
    if (unallocated-- <= 0) break
    values[index]++
  }
  return values.map(value => value / 100)
}

export function wheelErrors(form) {
  const issues = {}
  if (!form.name.trim() || form.name.trim().length > 100) issues.name = '请输入活动名称，最多 100 个字符'
  if (!validInt(form.maxChancesPerUser, 1) || form.maxChancesPerUser > MAX_PERSON_CHANCES) issues.maxChancesPerUser = '请输入 1 到 1000 的整数'
  if (form.prizes.length < 2 || form.prizes.length > MAX_PRIZES) issues.prizes = '请配置 2 到 12 个奖项'
  else if (form.prizes.filter(prize => prize.type === 'NONE').length !== 1) issues.prizes = '请配置一个「谢谢参与」选项'
  else if (!form.prizes.some(p => validInt(p.weight, 1) && p.weight <= MAX_PRIZE_WEIGHT)) issues.prizes = '至少一个奖项的权重必须大于 0'
  else if (form.enabled && !form.prizes.some(p => p.type !== 'NONE' && p.weight > 0 && p.totalStock > 0)) issues.prizes = '启用前至少配置一个有库存和权重的实际奖项'
  form.prizes.forEach((prize, index) => {
    const key = (field) => `prizes-${index}-${field}`
    if (!prize.name.trim() || prize.name.trim().length > 100) issues[key('name')] = '请输入奖品名称，最多 100 个字符'
    if (!Object.hasOwn(PRIZE_TYPES, prize.type)) issues[key('type')] = '请选择奖品类型'
    if (!validInt(prize.weight) || prize.weight > MAX_PRIZE_WEIGHT) issues[key('weight')] = `请输入 0 到 ${MAX_PRIZE_WEIGHT} 的整数`
    if (prize.type === 'COUPON' && !/^[1-9]\d*$/.test(prize.couponId)) issues[key('couponId')] = '请选择优惠券'
    if (prize.type !== 'NONE') {
      const used = prize.remainingStock == null ? 0 : Math.max(0, (prize.originalTotalStock ?? prize.totalStock) - prize.remainingStock)
      if (!validInt(prize.totalStock, used) || prize.totalStock > MAX_PRIZE_STOCK) issues[key('totalStock')] = `库存须为 ${used} 到 ${MAX_PRIZE_STOCK} 的整数`
    }
    if (prize.icon.trim() && !wheelIconPath.test(prize.icon.trim())) issues[key('icon')] = '图标必须使用本站 /file/ 上传地址'
  })
  return issues
}

export function wheelPayload(form) {
  return {
    name: form.name.trim(), enabled: form.enabled, maxChancesPerUser: form.maxChancesPerUser, rules: form.rules.trim(),
    prizes: form.prizes.map((prize, sortOrder) => ({
      ...(prize.id != null ? { id: prize.id } : {}),
      name: prize.name.trim(), icon: prize.icon.trim(), type: prize.type,
      couponId: prize.type === 'COUPON' ? prize.couponId : null,
      weight: prize.weight, totalStock: prize.type === 'NONE' ? 0 : prize.totalStock, sortOrder
    }))
  }
}
