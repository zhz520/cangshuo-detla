export const MAX_RULE_INT = 2147483647
export const MAX_RULE_PRICE = 99999999.99
export const validInt = (value, min = 0) => Number.isInteger(value) && value >= min && value <= MAX_RULE_INT
const flag = (value, fallback = false) => value == null ? fallback : value === true || value === 1

export function productRuleFields(product = {}) {
  return {
    preOrderNotice: product.preOrderNotice || '',
    minOrderQuantity: product.minOrderQuantity ?? 1,
    maxOrderQuantity: product.maxOrderQuantity ?? 0,
    virtualSales: product.virtualSales ?? 0,
    showSales: flag(product.showSales, true),
    priceHikeEnabled: flag(product.priceHikeEnabled),
    priceHikeStepSales: product.priceHikeStepSales ?? null,
    priceHikeAmount: product.priceHikeAmount ?? null,
    priceHikeCap: product.priceHikeCap ?? null,
    luckyWheelEnabled: flag(product.luckyWheelEnabled),
    luckyWheelId: product.luckyWheelId ?? null
  }
}

const validPrice = (value, min) => Number.isFinite(value) && value >= min && value <= MAX_RULE_PRICE &&
  Math.abs(value * 100 - Math.round(value * 100)) < 0.000002

export function productRuleErrors(form) {
  const errors = {}
  if (!validInt(form.minOrderQuantity, 1)) errors.minOrderQuantity = '最小下单数量须为正整数'
  if (!validInt(form.maxOrderQuantity)) errors.maxOrderQuantity = '最大下单数量须为非负整数'
  else if (form.maxOrderQuantity !== 0 && form.maxOrderQuantity < form.minOrderQuantity) {
    errors.maxOrderQuantity = '最大下单数量不能小于最小下单数量'
  }
  if (!validInt(form.virtualSales)) errors.virtualSales = '基础展示销量须为非负整数'
  if (form.priceHikeEnabled) {
    if (!validInt(form.priceHikeStepSales, 1)) errors.priceHikeStepSales = '每阶触发销量须为正整数'
    if (!validPrice(form.priceHikeAmount, 0.01)) errors.priceHikeAmount = '每次涨价金额须大于 0，最多两位小数'
    if (!validPrice(form.priceHikeCap, 0.01)) errors.priceHikeCap = '最高封顶价须大于 0，最多两位小数'
    else if (form.priceHikeCap < form.price) errors.priceHikeCap = '最高封顶价不能低于商品基础价'
  }
  if (form.luckyWheelEnabled && !/^[1-9]\d*$/.test(String(form.luckyWheelId ?? ''))) {
    errors.luckyWheelId = '请选择一个转盘活动'
  }
  return errors
}

// Display-only estimate, in integer cents; neither accepted nor sent as an order quote.
export function previewHike(form, realSales) {
  const errors = productRuleErrors(form)
  if (!form.priceHikeEnabled || !Number.isSafeInteger(realSales) || realSales < 0 ||
      !validPrice(form.price, 0) || Object.keys(errors).some(key => key.startsWith('priceHike'))) return null
  const base = BigInt(Math.round(form.price * 100)), step = BigInt(Math.round(form.priceHikeAmount * 100))
  const cap = BigInt(Math.round(form.priceHikeCap * 100))
  const estimate = base + BigInt(realSales) / BigInt(form.priceHikeStepSales) * step
  return (Number(estimate < cap ? estimate : cap) / 100).toFixed(2)
}
